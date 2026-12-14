package org.rodoco.jedit.plugins.povray;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gjt.sp.util.Log;
import org.rodoco.jedit.plugins.povray.PovrayConfig.ToolBinaries;

public class PovrayRenderService {

	private static final boolean WINDOWS = System.getProperty("os.name", "")
		.toLowerCase(Locale.ROOT)
		.contains("win");
	private static final Pattern TOKEN_PATTERN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|(\\S+)");
	private static final String SCENE_FILE_PLACEHOLDER = "%f";
	private static final String OUTPUT_FILE_PLACEHOLDER = "%o";

	public record RenderResult(int exitCode, Path outputImage, String consoleOutput) {
		public boolean isSuccess() {
			return exitCode == 0;
		}
	}

	public CompletableFuture<RenderResult> renderAsync(Path sceneFile, Path workDir, Charset charset,
			Consumer<String> onOutputLine) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return render(sceneFile, workDir, charset, onOutputLine);
			} catch (Exception ex) {
				throw new RuntimeException(ex);
			}
		});
	}

	public RenderResult render(Path sceneFile, Path workDir, Charset charset, Consumer<String> onOutputLine)
			throws IOException, InterruptedException {
		if (sceneFile == null || !Files.isRegularFile(sceneFile)) {
			throw new IllegalArgumentException("Fichier scène POV-Ray introuvable : " + sceneFile);
		}

		Path absSceneFile = sceneFile.toAbsolutePath();
		Path effectiveWorkDir = resolveWorkDir(absSceneFile, workDir);
		Charset effectiveCharset = (charset != null) ? charset : StandardCharsets.UTF_8;

		ToolBinaries binaries = PovrayConfig.load();
		String povrayExecutable = resolveExecutable(binaries);
		List<String> rawUserArgs = parseArgs(binaries != null ? binaries.povrayArgs() : null);
		List<String> includeDirs = PovrayConfig
			.parseIncludePaths(binaries != null ? binaries.povrayIncludePaths() : null);

		Path defaultOutput = buildDefaultSceneOutputPath(absSceneFile, effectiveWorkDir);

		boolean usesScenePlaceholder = rawUserArgs.stream()
			.anyMatch(arg -> arg.contains(SCENE_FILE_PLACEHOLDER));
		boolean usesOutputPlaceholder = rawUserArgs.stream()
			.anyMatch(arg -> arg.contains(OUTPUT_FILE_PLACEHOLDER));

		List<String> resolvedUserArgs = replacePlaceholders(rawUserArgs, absSceneFile, defaultOutput);
		Path expectedOutput = resolveExpectedOutputPath(effectiveWorkDir, resolvedUserArgs, defaultOutput);

		Path logDir = (expectedOutput != null && expectedOutput.getParent() != null) ? expectedOutput.getParent()
				: effectiveWorkDir;

		String exeName = Path.of(povrayExecutable)
			.getFileName()
			.toString()
			.toLowerCase(Locale.ROOT);
		boolean isWindowsGuiEngine = WINDOWS && exeName.startsWith("pvengine");

		String sceneLogFileName = null;
		List<String> effectiveUserArgs = resolvedUserArgs;
		Path primaryLogFile = null;
		Path secondaryLogFile = null;

		if (isWindowsGuiEngine) {
			effectiveUserArgs = stripExistingAllFileArgs(resolvedUserArgs);
			sceneLogFileName = buildSceneLogFileName(absSceneFile);
			primaryLogFile = logDir.resolve(sceneLogFileName);
			secondaryLogFile = effectiveWorkDir.resolve(sceneLogFileName);
		}

		final Path logToTail = primaryLogFile;
		final Path fallbackWorkDirLog = secondaryLogFile;

		List<String> command = buildCommand(povrayExecutable, absSceneFile, defaultOutput, expectedOutput,
				effectiveUserArgs, includeDirs, usesScenePlaceholder, usesOutputPlaceholder, sceneLogFileName);

		Log.log(Log.MESSAGE, this,
				"Lancement du rendu POV-Ray dans " + effectiveWorkDir + " : " + String.join(" ", command));

		ProcessBuilder pb = new ProcessBuilder(command);
		pb.directory(effectiveWorkDir.toFile());
		pb.redirectErrorStream(true);

		Process process = pb.start();
		StringBuilder outputLog = new StringBuilder();
		Object logLock = new Object();

		Consumer<String> recordLine = line -> {
			synchronized (logLock) {
				outputLog.append(line)
					.append(System.lineSeparator());
			}
			if (onOutputLine != null) {
				onOutputLine.accept(line);
			}
		};

		Thread streamReader = new Thread(() -> {
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(process.getInputStream(), effectiveCharset))) {
				String line;
				while ((line = reader.readLine()) != null) {
					recordLine.accept(line);
				}
			} catch (IOException ignored) {
			}
		}, "povray-stdout-reader");
		streamReader.setDaemon(true);
		streamReader.start();

		Thread logTailer = null;
		if (isWindowsGuiEngine && logToTail != null) {
			logTailer = new Thread(
					() -> tailLogFile(process, logToTail, fallbackWorkDirLog, effectiveCharset, recordLine),
					"povray-win-log-tailer");
			logTailer.setDaemon(true);
			logTailer.start();
		}

		int exitCode = process.waitFor();
		streamReader.join(2000);
		if (logTailer != null) {
			logTailer.join(2000);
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
		Path producedImage = (expectedOutput != null && Files.isRegularFile(expectedOutput)) ? expectedOutput : null;

		return new RenderResult(exitCode, producedImage, finalOutput);
	}

	private static String buildSceneLogFileName(Path absSceneFile) {
		String fileName = absSceneFile.getFileName()
			.toString();
		int dot = fileName.lastIndexOf('.');
		String baseName = (dot > 0) ? fileName.substring(0, dot) : fileName;
		return baseName + ".log";
	}

	private static List<String> stripExistingAllFileArgs(List<String> args) {
		List<String> filtered = new ArrayList<>(args.size());
		for (String arg : args) {
			String lower = arg.toLowerCase(Locale.ROOT);
			if (lower.startsWith("+ga") || lower.startsWith("-ga") || lower.startsWith("all_file=")) {
				continue;
			}
			filtered.add(arg);
		}
		return filtered;
	}

	private Path resolveWorkDir(Path absSceneFile, Path workDir) {
		if (workDir != null && Files.isDirectory(workDir)) {
			return workDir.toAbsolutePath();
		}
		Path parent = absSceneFile.getParent();
		return (parent != null) ? parent
				: Path.of(".")
					.toAbsolutePath();
	}

	private String resolveExecutable(ToolBinaries binaries) {
		if (binaries != null && binaries.povray() != null && !binaries.povray()
			.isBlank()) {
			return stripSurroundingQuotes(binaries.povray()
				.trim());
		}
		return WINDOWS ? "pvengine64.exe" : "povray";
	}

	private static Path buildDefaultSceneOutputPath(Path absSceneFile, Path workDir) {
		String fileName = absSceneFile.getFileName()
			.toString();
		int dot = fileName.lastIndexOf('.');
		String baseName = (dot > 0) ? fileName.substring(0, dot) : fileName;
		return workDir.resolve(baseName + ".png");
	}

	private static List<String> replacePlaceholders(List<String> rawArgs, Path absSceneFile, Path defaultOutput) {
		String scenePathStr = absSceneFile.toString();
		String outputPathStr = defaultOutput.toString();
		List<String> resolved = new ArrayList<>(rawArgs.size());
		for (String arg : rawArgs) {
			String replaced = arg.replace(SCENE_FILE_PLACEHOLDER, scenePathStr)
				.replace(OUTPUT_FILE_PLACEHOLDER, outputPathStr);
			resolved.add(stripSurroundingQuotes(replaced));
		}
		return resolved;
	}

	private List<String> buildCommand(String executable, Path absSceneFile, Path defaultOutput, Path expectedOutput,
			List<String> userArgs, List<String> includeDirs, boolean usesScenePlaceholder,
			boolean usesOutputPlaceholder, String sceneLogFileName) {
		List<String> cmd = new ArrayList<>();
		cmd.add(executable);

		String exeName = Path.of(executable)
			.getFileName()
			.toString()
			.toLowerCase(Locale.ROOT);
		boolean isWindowsGuiEngine = WINDOWS && exeName.startsWith("pvengine");

		if (isWindowsGuiEngine) {
			if (!containsSwitch(userArgs, "/EXIT")) {
				cmd.add("/EXIT");
			}
			if (!containsSwitch(userArgs, "/RENDER") && !usesScenePlaceholder && !hasInputFileArg(userArgs)) {
				cmd.add("/RENDER");
			}
		}

		for (String incDir : includeDirs) {
			cmd.add("+L" + incDir);
		}

		cmd.addAll(userArgs);

		if (sceneLogFileName != null && !sceneLogFileName.isBlank()) {
			cmd.add("+GA" + sceneLogFileName);
		}

		if (!usesScenePlaceholder && !hasInputFileArg(userArgs)) {
			cmd.add(absSceneFile.toString());
		}

		if (!usesOutputPlaceholder && !hasOutputFileArg(userArgs)) {
			Path targetOutput = (expectedOutput != null) ? expectedOutput : defaultOutput;
			cmd.add("+O" + targetOutput.toString());
		}

		if (!hasDisplayArg(userArgs)) {
			cmd.add("-D");
		}

		return cmd;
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

	private Path resolveExpectedOutputPath(Path workDir, List<String> userArgs, Path defaultOutput) {
		if (hasOutputFileArg(userArgs)) {
			for (String arg : userArgs) {
				String lower = arg.toLowerCase(Locale.ROOT);
				if (lower.startsWith("+o") || lower.startsWith("-o") || lower.startsWith("output_file_name=")) {
					String raw = arg.contains("=") ? arg.substring(arg.indexOf('=') + 1) : arg.substring(2);
					raw = stripSurroundingQuotes(raw.trim());
					if (!raw.isBlank()) {
						Path candidate = Path.of(raw);
						return candidate.isAbsolute() ? candidate : workDir.resolve(candidate);
					}
				}
			}
			return null;
		}
		return defaultOutput;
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

	public static List<String> parseArgs(String rawArgs) {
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

	private static boolean hasInputFileArg(List<String> args) {
		for (String arg : args) {
			String lower = arg.toLowerCase(Locale.ROOT);
			if (lower.startsWith("+i") || lower.startsWith("-i") || lower.startsWith("input_file_name=")) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasOutputFileArg(List<String> args) {
		for (String arg : args) {
			String lower = arg.toLowerCase(Locale.ROOT);
			if (lower.startsWith("+o") || lower.startsWith("-o") || lower.startsWith("output_file_name=")) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasDisplayArg(List<String> args) {
		for (String arg : args) {
			String lower = arg.toLowerCase(Locale.ROOT);
			if (lower.equals("+d") || lower.equals("-d") || lower.startsWith("display=")) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsSwitch(List<String> args, String targetSwitch) {
		for (String arg : args) {
			if (arg.equalsIgnoreCase(targetSwitch)) {
				return true;
			}
		}
		return false;
	}
}