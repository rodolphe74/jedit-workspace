package org.rodoco.jedit.plugins.povray.completion;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.gjt.sp.util.Log;

public final class PovraySnippets {
	private static final String ZIP_RESOURCE_PATH = "/PovraySnippets.zip";

	public static final class SnippetEntry {
		private final String label;
		private final String category;
		private final String entryName;
		private volatile String content;

		SnippetEntry(String label, String category, String entryName) {
			this.label = label;
			this.category = category;
			this.entryName = entryName;
		}

		public String getLabel() {
			return label;
		}

		public String getCategory() {
			return category;
		}

		public String getEntryName() {
			return entryName;
		}

		public String getContent() {
			if (content == null) {
				content = PovraySnippets.readEntryText(entryName);
			}
			return content;
		}

		@Override
		public String toString() {
			return label + "  [" + category + "]";
		}
	}

	private static final List<SnippetEntry> SNIPPETS = loadIndex();

	private PovraySnippets() {
	}

	private static List<SnippetEntry> loadIndex() {
		InputStream rawIn = PovraySnippets.class.getResourceAsStream(ZIP_RESOURCE_PATH);
		if (rawIn == null) {
			Log.log(Log.WARNING, PovraySnippets.class, "Archive introuvable : " + ZIP_RESOURCE_PATH);
			return Collections.emptyList();
		}

		List<SnippetEntry> entries = new ArrayList<>();
		int ignoredCount = 0;

		try (ZipInputStream zis = new ZipInputStream(rawIn)) {
			ZipEntry ze;
			while ((ze = zis.getNextEntry()) != null) {
				if (ze.isDirectory() || ze.getSize() == 0) {
					ignoredCount++;
					continue;
				}
				String name = ze.getName()
					.replace('\\', '/');
				if (!name.toLowerCase(Locale.ROOT)
					.endsWith(".txt")) {
					ignoredCount++;
					continue;
				}

				String baseName = extractBaseName(name);
				if (isSeparatorOrNoise(baseName)) {
					ignoredCount++;
					continue;
				}

				String category = extractCategory(name);
				String cleanTitle = cleanTitle(baseName);
				entries.add(new SnippetEntry(cleanTitle, category, name));
			}
		} catch (IOException ex) {
			Log.log(Log.ERROR, PovraySnippets.class, ex);
		}

		entries.sort(Comparator.comparing(SnippetEntry::getLabel, String.CASE_INSENSITIVE_ORDER));
		Log.log(Log.MESSAGE, PovraySnippets.class,
				"Indexation " + ZIP_RESOURCE_PATH + " : snippets=" + entries.size() + ", ignorés=" + ignoredCount);
		return Collections.unmodifiableList(entries);
	}

	private static String extractBaseName(String path) {
		int slash = path.lastIndexOf('/');
		String file = slash >= 0 ? path.substring(slash + 1) : path;
		int dot = file.lastIndexOf('.');
		return dot > 0 ? file.substring(0, dot) : file;
	}

	private static String extractCategory(String path) {
		String normalized = path.startsWith("Insert Menu/") ? path.substring("Insert Menu/".length()) : path;
		int lastSlash = normalized.lastIndexOf('/');
		if (lastSlash <= 0) {
			return "General";
		}
		return normalized.substring(0, lastSlash)
			.replace(" / ", " > ");
	}

	private static String cleanTitle(String rawBaseName) {
		// Retire les préfixes d'ordre du type "01 - ", "A2 - ", "1Z - "
		String cleaned = rawBaseName.replaceFirst("^[0-9A-Za-z]{1,2}\\s*-\\s*", "")
			.trim();
		return cleaned.isEmpty() ? rawBaseName.trim() : cleaned;
	}

	private static boolean isSeparatorOrNoise(String baseName) {
		String trimmed = baseName.trim();
		return trimmed.isEmpty() || "-".equals(trimmed) || trimmed.contains("---") || trimmed.toLowerCase(Locale.ROOT)
			.contains("attention very slow");
	}

	private static String readEntryText(String targetEntryName) {
		InputStream rawIn = PovraySnippets.class.getResourceAsStream(ZIP_RESOURCE_PATH);
		if (rawIn == null) {
			return "";
		}

		try (ZipInputStream zis = new ZipInputStream(rawIn)) {
			ZipEntry ze;
			while ((ze = zis.getNextEntry()) != null) {
				if (!ze.isDirectory() && targetEntryName.equals(ze.getName()
					.replace('\\', '/'))) {
					ByteArrayOutputStream out = new ByteArrayOutputStream();
					byte[] buf = new byte[4096];
					int read;
					while ((read = zis.read(buf)) != -1) {
						out.write(buf, 0, read);
					}
					String raw = out.toString(StandardCharsets.UTF_8);
					return raw.replace("\r\n", "\n")
						.replace('\r', '\n');
				}
			}
		} catch (IOException ex) {
			Log.log(Log.ERROR, PovraySnippets.class, ex);
		}
		return "";
	}

	public static List<SnippetEntry> findMatches(String query, int maxResults) {
		if (query == null || query.isEmpty() || maxResults <= 0) {
			return Collections.emptyList();
		}

		String q = query.toLowerCase(Locale.ROOT);
		List<SnippetEntry> prefixHits = new ArrayList<>();
		List<SnippetEntry> containsHits = new ArrayList<>();

		for (SnippetEntry s : SNIPPETS) {
			String labelLower = s.getLabel()
				.toLowerCase(Locale.ROOT);
			String catLower = s.getCategory()
				.toLowerCase(Locale.ROOT);
			if (labelLower.startsWith(q)) {
				prefixHits.add(s);
			} else if (labelLower.contains(q) || catLower.contains(q)) {
				containsHits.add(s);
			}
		}

		List<SnippetEntry> result = new ArrayList<>(Math.min(maxResults, prefixHits.size() + containsHits.size()));
		for (SnippetEntry s : prefixHits) {
			if (result.size() >= maxResults) {
				break;
			}
			result.add(s);
		}
		for (SnippetEntry s : containsHits) {
			if (result.size() >= maxResults) {
				break;
			}
			result.add(s);
		}
		return result;
	}

	public static List<SnippetEntry> getAllEntries() {
		return SNIPPETS;
	}
}