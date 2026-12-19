package org.rodoco.jedit.plugins.povray;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PovrayIncludeLibrary {

	private static final boolean WINDOWS = System.getProperty("os.name", "")
		.toLowerCase(Locale.ROOT)
		.contains("win");

	private static final Pattern TOKEN_PATTERN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|(\\S+)");

	private static final Pattern DECLARE_PATTERN = Pattern.compile(
			"#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(texture|pigment|finish|material|interior)\\b",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern INCLUDE_PATTERN = Pattern.compile("#include\\s+\"([^\"]+)\"",
			Pattern.CASE_INSENSITIVE);

	public record PresetEntry(String identifier, String kind, String fileName, File sourceFile) {
		@Override
		public String toString() {
			return identifier + " (" + kind + " - " + fileName + ")";
		}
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

	public static List<String> buildPovrayCommand(File currentBufferFile, File sceneFile, File outputPng, int width,
			int height) {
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
			if (lower.startsWith("+o") || lower.startsWith("+w") || lower.startsWith("+h")) {
				continue;
			}
			userArgs.add(arg);
		}

		List<String> cmd = new ArrayList<>();
		cmd.add(binary);

		if (isWindowsGuiEngine) {
//			cmd.add("/EXIT");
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
		cmd.add("-A");
		cmd.add("+D");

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