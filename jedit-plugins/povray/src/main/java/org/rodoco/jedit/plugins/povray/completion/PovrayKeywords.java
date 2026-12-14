package org.rodoco.jedit.plugins.povray.completion;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.gjt.sp.util.Log;

public final class PovrayKeywords {
	private static final String RESOURCE_PATH = "/povray-keywords.txt";
	private static final List<String> KEYWORDS = loadKeywords();

	private PovrayKeywords() {
	}

	private static List<String> loadKeywords() {
		InputStream in = PovrayKeywords.class.getResourceAsStream(RESOURCE_PATH);
		if (in == null) {
			Log.log(Log.ERROR, PovrayKeywords.class, "Ressource introuvable : " + RESOURCE_PATH);
			return Collections.emptyList();
		}

		List<String> list = new ArrayList<>();
		int hashCount = 0;
		int skippedCount = 0;

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
			String line;
			int lineNumber = 0;
			while ((line = reader.readLine()) != null) {
				lineNumber++;
				String trimmed = line.trim();
				if (trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith(";")) {
					skippedCount++;
					continue;
				}
				if (trimmed.startsWith("#")) {
					if (trimmed.length() > 1 && Character.isLetter(trimmed.charAt(1))) {
						list.add(trimmed);
						hashCount++;
					} else {
						skippedCount++;
						Log.log(Log.DEBUG, PovrayKeywords.class,
								"Ligne ignorée (" + lineNumber + ") : '" + trimmed + "'");
					}
					continue;
				}
				list.add(trimmed);
			}
		} catch (IOException ex) {
			Log.log(Log.ERROR, PovrayKeywords.class, ex);
		}

		Log.log(Log.MESSAGE, PovrayKeywords.class, "Chargement " + RESOURCE_PATH + " : total=" + list.size()
				+ ", directives#=" + hashCount + ", ignorées=" + skippedCount);
		return Collections.unmodifiableList(list);
	}

	public static List<String> findMatches(String prefix, int maxResults) {
		if (prefix == null || prefix.isEmpty()) {
			Log.log(Log.DEBUG, PovrayKeywords.class, "findMatches: prefix vide ou null");
			return Collections.emptyList();
		}

		List<String> matches = KEYWORDS.stream()
			.filter(kw -> kw.startsWith(prefix) && !kw.equals(prefix))
			.limit(maxResults)
			.collect(Collectors.toList());

		Log.log(Log.DEBUG, PovrayKeywords.class,
				"findMatches: prefix='" + prefix + "', max=" + maxResults + " -> " + matches.size() + " résultat(s)");
		return matches;
	}
}