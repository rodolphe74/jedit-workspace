package org.rodoco.jedit.plugins.povray.texture;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.rodoco.jedit.plugins.povray.PovrayConfig;

public final class PovrayIncludeLibrary {

	private static final boolean WINDOWS = System.getProperty("os.name", "")
		.toLowerCase(Locale.ROOT)
		.contains("win");

	private static final Pattern TOKEN_PATTERN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|(\\S+)");

	private static final Pattern DECLARE_PATTERN = Pattern.compile(
			"#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(texture|pigment|finish|material|interior)\\b",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern DECLARE_TEXTURE_PATTERN = Pattern
		.compile("#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*texture\\s*\\{", Pattern.CASE_INSENSITIVE);

	private static final Pattern MESH2_DECLARE_PATTERN = Pattern
		.compile("#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*mesh2\\s*\\{", Pattern.CASE_INSENSITIVE);

	private static final Pattern INCLUDE_PATTERN = Pattern.compile("#include\\s+\"([^\"]+)\"",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern OUTSIDE_INT_PATTERN = Pattern.compile("\\b\\d+\\b");

	public record PresetEntry(String identifier, String kind, String fileName, File sourceFile) {
		@Override
		public String toString() {
			return identifier + " (" + kind + " - " + fileName + ")";
		}
	}

	public record RenderResult(int exitCode, Path outputImage, String consoleOutput) {
		public boolean isSuccess() {
			return exitCode == 0;
		}
	}

	public record Mesh2TextureSlot(int index, String rawTextureBlock, int faceCount) {
		public boolean isUsed() {
			return faceCount > 0;
		}
	}

	public record Mesh2TextureInfo(String identifier, Path sourceFile, int listStart, int listEnd,
			List<Mesh2TextureSlot> slots, boolean hasFaceTextureIndices, Set<Integer> usedSlotIndices) {
		@Override
		public String toString() {
			String fileLabel = sourceFile != null ? sourceFile.getFileName()
				.toString() : "buffer";
			int activeCount = usedSlotIndices != null ? usedSlotIndices.size() : 0;
			String status = activeCount > 0 ? "[ACTIF]" : "[INUTILISE]";
			return status + " " + identifier + " (" + activeCount + "/" + slots.size() + " slot(s) actifs - "
					+ fileLabel + ")";
		}
	}

	private record FaceIndexUsage(boolean hasIndices, Set<Integer> usedIndices, Map<Integer, Integer> counts) {
	}

	private PovrayIncludeLibrary() {
	}

	public static List<File> getIncludeDirectories(File currentBufferFile) {
		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		Set<File> ordered = new LinkedHashSet<>();

		if (currentBufferFile != null && currentBufferFile.getParentFile() != null) {
			addIfDir(ordered, currentBufferFile.getParentFile());
		}
		if (cfg != null) {
			for (String raw : PovrayConfig.parseIncludePaths(cfg.povrayIncludePaths())) {
				addIfDir(ordered, new File(raw));
			}
		}
		return new ArrayList<>(ordered);
	}

	public static List<File> listIncFiles(File currentBufferFile) {
		List<File> dirs = getIncludeDirectories(currentBufferFile);
		List<File> files = new ArrayList<>();
		Set<String> seenNames = new LinkedHashSet<>();

		for (File dir : dirs) {
			File[] entries = dir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT)
				.endsWith(".inc"));
			if (entries == null) {
				continue;
			}
			for (File f : entries) {
				if (f.isFile() && seenNames.add(f.getName()
					.toLowerCase(Locale.ROOT))) {
					files.add(f);
				}
			}
		}
		return files;
	}

	public static List<String> parseIncludes(String povSource) {
		Set<String> includes = new LinkedHashSet<>();
		if (povSource == null || povSource.isBlank()) {
			return List.of();
		}
		Matcher m = INCLUDE_PATTERN.matcher(povSource);
		while (m.find()) {
			String inc = m.group(1)
				.trim();
			if (!inc.isEmpty()) {
				includes.add(inc);
			}
		}
		return new ArrayList<>(includes);
	}

	public static List<String> parseDeclaredTextures(String povSource) {
		if (povSource == null || povSource.isBlank()) {
			return List.of();
		}
		String stripped = stripComments(povSource);
		Set<String> names = new LinkedHashSet<>();
		Matcher m = DECLARE_TEXTURE_PATTERN.matcher(stripped);
		while (m.find()) {
			names.add(m.group(1));
		}
		return new ArrayList<>(names);
	}

	public static List<Mesh2TextureInfo> findMesh2TextureLists(File currentBufferFile, String bufferSource) {
		List<Mesh2TextureInfo> results = new ArrayList<>();
		if (bufferSource != null && !bufferSource.isBlank()) {
			results.addAll(extractMesh2TextureLists(bufferSource, null));
		}

		Set<Path> visited = new LinkedHashSet<>();
		List<Path> searchDirs = new ArrayList<>();
		for (File dir : getIncludeDirectories(currentBufferFile)) {
			searchDirs.add(dir.toPath()
				.toAbsolutePath()
				.normalize());
		}

		for (String inc : parseIncludes(bufferSource)) {
			Path resolved = resolveIncludePath(inc, searchDirs);
			if (resolved == null || !Files.isRegularFile(resolved) || !visited.add(resolved)) {
				continue;
			}
			try {
				String incContent = Files.readString(resolved, StandardCharsets.UTF_8);
				results.addAll(extractMesh2TextureLists(incContent, resolved));
			} catch (IOException ignored) {
			}
		}
		return results;
	}

	/**
	 * Patch pur en memoire : n'effectue aucune E/S disque. A utiliser dans les
	 * boucles de patch multiples sur une source deja triee par listStart()
	 * decroissant.
	 */
	public static String patchTextureListInSource(String source, Mesh2TextureInfo target,
			Map<Integer, String> slotToDeclaredTexture) {
		if (source == null || target == null || slotToDeclaredTexture == null || slotToDeclaredTexture.isEmpty()) {
			return source;
		}
		List<Mesh2TextureSlot> slots = target.slots();
		if (slots.isEmpty() || target.listStart() < 0 || target.listEnd() <= target.listStart()
				|| target.listEnd() > source.length()) {
			return source;
		}

		StringBuilder replacement = new StringBuilder();
		replacement.append("texture_list {\n\t\t")
			.append(slots.size());
		for (Mesh2TextureSlot slot : slots) {
			String mappedTex = slotToDeclaredTexture.get(slot.index());
			replacement.append(",\n\t\t");
			if (mappedTex != null && !mappedTex.isBlank()) {
				replacement.append("texture { ")
					.append(mappedTex.trim())
					.append(" }");
			} else {
				replacement.append(slot.rawTextureBlock()
					.trim());
			}
		}
		replacement.append("\n\t}");

		return source.substring(0, target.listStart()) + replacement + source.substring(target.listEnd());
	}

	public static String applyTextureListPatchToSource(String source, Mesh2TextureInfo target,
			Map<Integer, String> slotToDeclaredTexture, boolean createBackup) throws IOException {
		String updated = patchTextureListInSource(source, target, slotToDeclaredTexture);
		if (updated == null || updated.equals(source)) {
			return source;
		}
		if (target != null && target.sourceFile() != null) {
			if (createBackup) {
				Path bak = target.sourceFile()
					.resolveSibling(target.sourceFile()
						.getFileName() + ".bak");
				Files.copy(target.sourceFile(), bak, StandardCopyOption.REPLACE_EXISTING);
			}
			Files.writeString(target.sourceFile(), updated, StandardCharsets.UTF_8);
		}
		return updated;
	}

	private static List<Mesh2TextureInfo> extractMesh2TextureLists(String source, Path sourceFile) {
		List<Mesh2TextureInfo> list = new ArrayList<>();
		Matcher m = MESH2_DECLARE_PATTERN.matcher(source);
		while (m.find()) {
			String ident = m.group(1);
			int meshOpenBrace = source.indexOf('{', m.end() - 1);
			if (meshOpenBrace < 0) {
				continue;
			}
			int meshCloseBrace = findMatchingBrace(source, meshOpenBrace);
			if (meshCloseBrace < 0) {
				continue;
			}

			String meshBody = source.substring(meshOpenBrace + 1, meshCloseBrace);
			int relIdx = indexOfKeywordOutsideComments(meshBody, "texture_list");
			if (relIdx < 0) {
				continue;
			}
			int listOpenBrace = meshBody.indexOf('{', relIdx);
			if (listOpenBrace < 0) {
				continue;
			}
			int listCloseBrace = findMatchingBrace(meshBody, listOpenBrace);
			if (listCloseBrace < 0) {
				continue;
			}

			int absListStart = meshOpenBrace + 1 + relIdx;
			int absListEnd = meshOpenBrace + 1 + listCloseBrace + 1;
			String listContent = meshBody.substring(listOpenBrace + 1, listCloseBrace);
			List<Mesh2TextureSlot> rawSlots = parseTextureListSlots(listContent);
			if (!rawSlots.isEmpty()) {
				FaceIndexUsage usage = analyzeFaceTextureUsage(meshBody, rawSlots.size());
				List<Mesh2TextureSlot> enrichedSlots = new ArrayList<>(rawSlots.size());
				for (Mesh2TextureSlot s : rawSlots) {
					int count = usage.counts()
						.getOrDefault(s.index(), 0);
					enrichedSlots.add(new Mesh2TextureSlot(s.index(), s.rawTextureBlock(), count));
				}
				list.add(new Mesh2TextureInfo(ident, sourceFile, absListStart, absListEnd, enrichedSlots,
						usage.hasIndices(), usage.usedIndices()));
			}
		}
		return list;
	}

	private static FaceIndexUsage analyzeFaceTextureUsage(String meshBody, int slotCount) {
		Map<Integer, Integer> counts = new LinkedHashMap<>();
		Set<Integer> used = new LinkedHashSet<>();

		int faceIdx = indexOfKeywordOutsideComments(meshBody, "face_indices");
		if (faceIdx < 0) {
			return new FaceIndexUsage(false, used, counts);
		}
		int openBrace = meshBody.indexOf('{', faceIdx);
		if (openBrace < 0) {
			return new FaceIndexUsage(false, used, counts);
		}
		int closeBrace = findMatchingBrace(meshBody, openBrace);
		if (closeBrace < 0) {
			return new FaceIndexUsage(false, used, counts);
		}

		String body = stripComments(meshBody.substring(openBrace + 1, closeBrace));
		int firstComma = body.indexOf(',');
		String itemsPart = (firstComma >= 0) ? body.substring(firstComma + 1) : body;

		List<String> outsideVectors = new ArrayList<>();
		int depth = 0;
		int start = 0;
		for (int i = 0; i < itemsPart.length(); i++) {
			char c = itemsPart.charAt(i);
			if (c == '<') {
				if (depth == 0 && i > start) {
					outsideVectors.add(itemsPart.substring(start, i));
				}
				depth++;
			} else if (c == '>') {
				depth = Math.max(0, depth - 1);
				start = i + 1;
			}
		}
		if (start < itemsPart.length()) {
			outsideVectors.add(itemsPart.substring(start));
		}

		boolean hasIndices = false;
		Matcher intMatcher = OUTSIDE_INT_PATTERN.matcher(String.join(" ", outsideVectors));
		while (intMatcher.find()) {
			int idx = Integer.parseInt(intMatcher.group());
			hasIndices = true;
			if (idx >= 0 && idx < slotCount) {
				used.add(idx);
				counts.merge(idx, 1, Integer::sum);
			}
		}
		return new FaceIndexUsage(hasIndices, used, counts);
	}

	private static List<Mesh2TextureSlot> parseTextureListSlots(String listContent) {
		List<Mesh2TextureSlot> slots = new ArrayList<>();
		int len = listContent.length();
		int i = 0;

		while (i < len && Character.isWhitespace(listContent.charAt(i))) {
			i++;
		}
		while (i < len && Character.isDigit(listContent.charAt(i))) {
			i++;
		}

		int slotIdx = 0;
		while (i < len) {
			int texPos = indexOfKeywordOutsideComments(listContent.substring(i), "texture");
			if (texPos < 0) {
				break;
			}
			int absTexStart = i + texPos;
			int braceOpen = listContent.indexOf('{', absTexStart);
			if (braceOpen < 0) {
				break;
			}
			int braceClose = findMatchingBrace(listContent, braceOpen);
			if (braceClose < 0) {
				break;
			}
			String rawBlock = listContent.substring(absTexStart, braceClose + 1);
			slots.add(new Mesh2TextureSlot(slotIdx++, rawBlock, 0));
			i = braceClose + 1;
		}
		return slots;
	}

	private static int indexOfKeywordOutsideComments(String text, String keyword) {
		int idx = 0;
		while (idx < text.length()) {
			if (text.startsWith("//", idx)) {
				int nl = text.indexOf('\n', idx + 2);
				if (nl < 0) {
					return -1;
				}
				idx = nl + 1;
				continue;
			}
			if (text.startsWith("/*", idx)) {
				int end = text.indexOf("*/", idx + 2);
				if (end < 0) {
					return -1;
				}
				idx = end + 2;
				continue;
			}
			if (text.startsWith(keyword, idx)) {
				boolean beforeOk = idx == 0 || !Character.isJavaIdentifierPart(text.charAt(idx - 1));
				int afterIdx = idx + keyword.length();
				boolean afterOk = afterIdx >= text.length() || !Character.isJavaIdentifierPart(text.charAt(afterIdx));
				if (beforeOk && afterOk) {
					return idx;
				}
			}
			idx++;
		}
		return -1;
	}

	private static int findMatchingBrace(String text, int openBraceIdx) {
		int depth = 0;
		boolean inLineComment = false;
		boolean inBlockComment = false;
		boolean inString = false;

		for (int i = openBraceIdx; i < text.length(); i++) {
			char c = text.charAt(i);
			char next = (i + 1 < text.length()) ? text.charAt(i + 1) : '\0';

			if (inLineComment) {
				if (c == '\n') {
					inLineComment = false;
				}
				continue;
			}
			if (inBlockComment) {
				if (c == '*' && next == '/') {
					inBlockComment = false;
					i++;
				}
				continue;
			}
			if (inString) {
				if (c == '\\') {
					i++;
				} else if (c == '"') {
					inString = false;
				}
				continue;
			}
			if (c == '/' && next == '/') {
				inLineComment = true;
				i++;
				continue;
			}
			if (c == '/' && next == '*') {
				inBlockComment = true;
				i++;
				continue;
			}
			if (c == '"') {
				inString = true;
				continue;
			}
			if (c == '{') {
				depth++;
			} else if (c == '}') {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

	private static Path resolveIncludePath(String inc, List<Path> dirs) {
		Path direct = Path.of(inc);
		if (direct.isAbsolute() && Files.isRegularFile(direct)) {
			return direct.toAbsolutePath()
				.normalize();
		}
		for (Path dir : dirs) {
			Path candidate = dir.resolve(inc)
				.toAbsolutePath()
				.normalize();
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	private static String stripComments(String content) {
		return content.replaceAll("(?s)/\\*.*?\\*/", " ")
			.replaceAll("//[^\\r\\n]*", " ");
	}

	public static List<PresetEntry> scanPresets(File currentBufferFile) {
		List<PresetEntry> result = new ArrayList<>();
		for (File inc : listIncFiles(currentBufferFile)) {
			String content = readIncFile(inc);
			if (content.isEmpty()) {
				continue;
			}
			Matcher m = DECLARE_PATTERN.matcher(content);
			while (m.find()) {
				result.add(new PresetEntry(m.group(1), m.group(2)
					.toLowerCase(Locale.ROOT), inc.getName(), inc));
			}
		}
		return result;
	}

	public static CompletableFuture<RenderResult> renderAsync(File currentBufferFile, File sceneFile, File outputPng,
			int width, int height, boolean antiAliasing, Charset charset, Consumer<String> onOutputLine) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return render(currentBufferFile, sceneFile, outputPng, width, height, antiAliasing, charset,
						onOutputLine);
			} catch (Exception ex) {
				throw new RuntimeException(ex);
			}
		});
	}

	public static RenderResult render(File currentBufferFile, File sceneFile, File outputPng, int width, int height,
			boolean antiAliasing, Charset charset, Consumer<String> onOutputLine)
			throws IOException, InterruptedException {
		if (sceneFile == null || !Files.isRegularFile(sceneFile.toPath())) {
			throw new IllegalArgumentException("Fichier scène POV-Ray introuvable : " + sceneFile);
		}

		Path absSceneFile = sceneFile.toPath()
			.toAbsolutePath();
		Path effectiveWorkDir = resolveWorkDir(absSceneFile, currentBufferFile);
		Path expectedOutput = (outputPng != null) ? outputPng.toPath()
			.toAbsolutePath() : buildDefaultSceneOutputPath(absSceneFile, effectiveWorkDir);
		Charset effectiveCharset = (charset != null) ? charset : StandardCharsets.UTF_8;

		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		String binary = resolveExecutable(cfg);
		boolean isWindowsGuiEngine = isWindowsGuiEngine(binary);

		String sceneLogFileName = null;
		Path primaryLogFile = null;
		Path secondaryLogFile = null;
		if (isWindowsGuiEngine) {
			sceneLogFileName = buildSceneLogFileName(absSceneFile);
			Path logDir = (expectedOutput.getParent() != null) ? expectedOutput.getParent() : effectiveWorkDir;
			primaryLogFile = logDir.resolve(sceneLogFileName);
			secondaryLogFile = effectiveWorkDir.resolve(sceneLogFileName);
			Files.deleteIfExists(primaryLogFile);
			Files.deleteIfExists(secondaryLogFile);
		}

		List<String> command = buildCommandInternal(currentBufferFile, absSceneFile.toFile(), expectedOutput.toFile(),
				width, height, antiAliasing, sceneLogFileName);

		ProcessBuilder pb = new ProcessBuilder(command);
		pb.directory(effectiveWorkDir.toFile());
		pb.redirectErrorStream(true);

		Process process = pb.start();
		StringBuilder outputLog = new StringBuilder();
		Set<String> seenLines = new LinkedHashSet<>();
		Object logLock = new Object();

		Consumer<String> recordLine = line -> {
			synchronized (logLock) {
				if (seenLines.add(line)) {
					outputLog.append(line)
						.append(System.lineSeparator());
					if (onOutputLine != null) {
						onOutputLine.accept(line);
					}
				}
			}
		};

		final Path logToTail = primaryLogFile;
		final Path fallbackWorkDirLog = secondaryLogFile;

		Thread streamReader = new Thread(() -> {
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(process.getInputStream(), effectiveCharset))) {
				String line;
				while ((line = reader.readLine()) != null) {
					recordLine.accept(line);
				}
			} catch (IOException ignored) {
			}
		}, "povray-include-stdout-reader");
		streamReader.setDaemon(true);
		streamReader.start();

		Thread logTailer = null;
		if (isWindowsGuiEngine && logToTail != null) {
			logTailer = new Thread(
					() -> tailLogFile(process, logToTail, fallbackWorkDirLog, effectiveCharset, recordLine),
					"povray-include-win-log-tailer");
			logTailer.setDaemon(true);
			logTailer.start();
		}

		int exitCode = process.waitFor();
		streamReader.join(2000L);
		if (logTailer != null) {
			logTailer.join(2000L);
		}
		if (isWindowsGuiEngine) {
			Path actualLog = resolveExistingLogPath(logToTail, fallbackWorkDirLog);
			if (actualLog != null) {
				readRemainingLines(actualLog, effectiveCharset, 0L, recordLine);
			}
		}

		String finalOutput;
		synchronized (logLock) {
			finalOutput = outputLog.toString();
		}
		Path producedImage = Files.isRegularFile(expectedOutput) ? expectedOutput : null;
		return new RenderResult(exitCode, producedImage, finalOutput);
	}

	public static List<String> buildPovrayCommand(File currentBufferFile, File sceneFile, File outputPng, int width,
			int height) {
		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		String binary = resolveExecutable(cfg);
		String sceneLogFileName = isWindowsGuiEngine(binary) && sceneFile != null
				? buildSceneLogFileName(sceneFile.toPath()
					.toAbsolutePath())
				: null;
		return buildCommandInternal(currentBufferFile, sceneFile, outputPng, width, height, false, sceneLogFileName);
	}

	private static List<String> buildCommandInternal(File currentBufferFile, File sceneFile, File outputPng, int width,
			int height, boolean antiAliasing, String sceneLogFileName) {
		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		String binary = resolveExecutable(cfg);
		boolean isWindowsGuiEngine = isWindowsGuiEngine(binary);

		List<String> parsedArgs = parseArgs(cfg != null ? cfg.povrayArgs() : null);
		List<String> userArgs = new ArrayList<>();
		boolean hasExitSwitch = false;
		boolean hasRenderSwitch = false;
		boolean hasInputArg = false;

		for (String arg : parsedArgs) {
			String lower = arg.toLowerCase(Locale.ROOT);
			if ("/exit".equals(lower) || "-exit".equals(lower)) {
				hasExitSwitch = true;
				continue;
			}
			if ("/render".equals(lower)) {
				hasRenderSwitch = true;
				continue;
			}
			if (lower.startsWith("+i") || lower.startsWith("-i") || lower.startsWith("input_file_name=")) {
				hasInputArg = true;
			}
			if (lower.startsWith("+o") || lower.startsWith("+w") || lower.startsWith("+h") || lower.startsWith("+ga")
					|| lower.startsWith("-ga") || lower.startsWith("all_file=")) {
				continue;
			}
			userArgs.add(arg);
		}

		List<String> cmd = new ArrayList<>();
		cmd.add(binary);

		if (isWindowsGuiEngine) {
			cmd.add("/EXIT");
			if (!hasRenderSwitch && !hasInputArg && !containsScenePlaceholder(userArgs)) {
				cmd.add("/RENDER");
			}
		} else if (hasExitSwitch) {
			// Ignore /EXIT on non-Windows GUI binaries
		}

		cmd.add("+I" + sceneFile.getAbsolutePath());
		cmd.add("+O" + outputPng.getAbsolutePath());
		cmd.add("+W" + width);
		cmd.add("+H" + height);
		cmd.add(antiAliasing ? "+A0.3" : "-A");
		cmd.add("+D");

		if (isWindowsGuiEngine && sceneLogFileName != null && !sceneLogFileName.isBlank()) {
			cmd.add("+GA" + sceneLogFileName);
		}

		for (File dir : getIncludeDirectories(currentBufferFile)) {
			cmd.add("+L" + dir.getAbsolutePath());
		}

		String scenePathStr = sceneFile.getAbsolutePath();
		String outputPathStr = outputPng.getAbsolutePath();
		for (String arg : userArgs) {
			cmd.add(stripSurroundingQuotes(arg.replace("%f", scenePathStr)
				.replace("%o", outputPathStr)));
		}
		return cmd;
	}

	private static Path resolveWorkDir(Path absSceneFile, File currentBufferFile) {
		if (currentBufferFile != null && currentBufferFile.getParentFile() != null && currentBufferFile.getParentFile()
			.isDirectory()) {
			return currentBufferFile.getParentFile()
				.toPath()
				.toAbsolutePath();
		}
		Path parent = absSceneFile.getParent();
		return (parent != null) ? parent
				: Path.of(".")
					.toAbsolutePath();
	}

	private static Path buildDefaultSceneOutputPath(Path absSceneFile, Path workDir) {
		String fileName = absSceneFile.getFileName()
			.toString();
		int dot = fileName.lastIndexOf('.');
		String baseName = (dot > 0) ? fileName.substring(0, dot) : fileName;
		return workDir.resolve(baseName + ".png");
	}

	private static String buildSceneLogFileName(Path absSceneFile) {
		String fileName = absSceneFile.getFileName()
			.toString();
		int dot = fileName.lastIndexOf('.');
		String baseName = (dot > 0) ? fileName.substring(0, dot) : fileName;
		return baseName + ".log";
	}

	private static Path resolveExistingLogPath(Path primary, Path secondary) {
		if (primary != null && Files.isRegularFile(primary)) {
			return primary;
		}
		if (secondary != null && Files.isRegularFile(secondary)) {
			return secondary;
		}
		return null;
	}

	private static void tailLogFile(Process process, Path primaryLog, Path secondaryLog, Charset charset,
			Consumer<String> recordLine) {
		long offset = 0L;
		while (true) {
			Path currentLog = resolveExistingLogPath(primaryLog, secondaryLog);
			if (currentLog != null) {
				offset = readRemainingLines(currentLog, charset, offset, recordLine);
			}
			if (!process.isAlive()) {
				break;
			}
			try {
				Thread.sleep(150L);
			} catch (InterruptedException ie) {
				Thread.currentThread()
					.interrupt();
				break;
			}
		}
	}

	private static long readRemainingLines(Path logFile, Charset charset, long startOffset,
			Consumer<String> recordLine) {
		if (!Files.isRegularFile(logFile)) {
			return startOffset;
		}
		try (RandomAccessFile raf = new RandomAccessFile(logFile.toFile(), "r")) {
			long len = raf.length();
			if (len < startOffset) {
				startOffset = 0L;
			}
			if (len == startOffset) {
				return startOffset;
			}
			raf.seek(startOffset);
			byte[] buffer = new byte[(int) (len - startOffset)];
			raf.readFully(buffer);
			String chunk = new String(buffer, charset).replace("\r\n", "\n")
				.replace('\r', '\n');
			int lastNewline = chunk.lastIndexOf('\n');
			if (lastNewline < 0) {
				return startOffset;
			}
			String completePart = chunk.substring(0, lastNewline);
			for (String line : completePart.split("\n", -1)) {
				recordLine.accept(line);
			}
			return startOffset + completePart.getBytes(charset).length + 1L;
		} catch (IOException ignored) {
			return startOffset;
		}
	}

	private static String resolveExecutable(PovrayConfig.ToolBinaries cfg) {
		if (cfg != null && cfg.povray() != null && !cfg.povray()
			.isBlank()) {
			return stripSurroundingQuotes(cfg.povray()
				.trim());
		}
		return WINDOWS ? "pvengine64.exe" : "povray";
	}

	private static boolean isWindowsGuiEngine(String executable) {
		if (!WINDOWS || executable == null || executable.isBlank()) {
			return false;
		}
		String exeName = new File(executable).getName()
			.toLowerCase(Locale.ROOT);
		return exeName.startsWith("pvengine");
	}

	private static boolean containsScenePlaceholder(List<String> args) {
		for (String arg : args) {
			if (arg.contains("%f")) {
				return true;
			}
		}
		return false;
	}

	private static List<String> parseArgs(String rawArgs) {
		List<String> result = new ArrayList<>();
		if (rawArgs == null || rawArgs.isBlank()) {
			return result;
		}
		Matcher matcher = TOKEN_PATTERN.matcher(rawArgs);
		while (matcher.find()) {
			if (matcher.group(1) != null) {
				result.add(matcher.group(1));
			} else if (matcher.group(2) != null) {
				result.add(matcher.group(2));
			} else if (matcher.group(3) != null) {
				result.add(matcher.group(3));
			}
		}
		return result;
	}

	private static String stripSurroundingQuotes(String value) {
		if (value == null || value.length() < 2) {
			return value;
		}
		char first = value.charAt(0);
		char last = value.charAt(value.length() - 1);
		if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
			return value.substring(1, value.length() - 1);
		}
		return value;
	}

	private static void addIfDir(Set<File> target, File dir) {
		try {
			File canonical = dir.getCanonicalFile();
			if (canonical.isDirectory()) {
				target.add(canonical);
			}
		} catch (IOException ignored) {
			if (dir.isDirectory()) {
				target.add(dir);
			}
		}
	}

	private static String readIncFile(File f) {
		for (Charset cs : List.of(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)) {
			try {
				return Files.readString(f.toPath(), cs);
			} catch (IOException ignored) {
			}
		}
		return "";
	}
}