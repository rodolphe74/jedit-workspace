package org.rodoco.jedit.plugins.povray;

import java.util.ArrayList;
import java.util.List;
import org.gjt.sp.jedit.jEdit;

public final class PovrayConfig {

	public static final String PROP_BINARY = "povray.binary";
	public static final String PROP_ARGS = "povray.args";
	public static final String PROP_INCLUDE_PATHS = "povray.include-paths";

	public record ToolBinaries(String povray, String povrayArgs, String povrayIncludePaths) {
	}

	private PovrayConfig() {
	}

	public static ToolBinaries load() {
		String binary = jEdit.getProperty(PROP_BINARY, "");
		String args = jEdit.getProperty(PROP_ARGS, "");
		String includes = jEdit.getProperty(PROP_INCLUDE_PATHS, "");
		return new ToolBinaries(binary, args, includes);
	}

	public static void save(ToolBinaries binaries) {
		jEdit.setProperty(PROP_BINARY, binaries.povray() != null ? binaries.povray().trim() : "");
		jEdit.setProperty(PROP_ARGS, binaries.povrayArgs() != null ? binaries.povrayArgs().trim() : "");
		jEdit.setProperty(PROP_INCLUDE_PATHS,
				binaries.povrayIncludePaths() != null ? binaries.povrayIncludePaths().trim() : "");
	}

	public static List<String> parseIncludePaths(String rawPaths) {
		List<String> paths = new ArrayList<>();
		if (rawPaths == null || rawPaths.isBlank()) {
			return paths;
		}
		for (String part : rawPaths.split(";")) {
			String trimmed = part.trim();
			if (!trimmed.isEmpty()) {
				paths.add(trimmed);
			}
		}
		return paths;
	}
}
