package org.gjt.sp.jedit.rco;

import java.awt.Color;
import java.awt.Font;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.gjt.sp.jedit.jEdit;
import org.gjt.sp.jedit.syntax.SyntaxStyle;
import org.gjt.sp.jedit.syntax.Token;
import org.gjt.sp.util.Log;

public final class EditorThemeManager {
	public static final String DEFAULT_THEMES_DIR = "/themes";
	public static final String USER_OVERRIDE_SUFFIX = ".userOverride";

	private static EditorTheme currentTheme = EditorTheme.createSampleDark("Monospaced", 13);

	public static final String THEME_PROPERTY = "options.theme.selected";
	public static final String DEFAULT_THEME_PATH = "/themes/gruvbox-dark.properties";

	private static String loadedThemePath = null;

	private EditorThemeManager() {
	}

	public static final class ThemeEntry {
		private final String name;
		private final String path;

		public ThemeEntry(String name, String path) {
			this.name = Objects.requireNonNull(name, "name");
			this.path = Objects.requireNonNull(path, "path");
		}

		public String name() {
			return name;
		}

		public String path() {
			return path;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o)
				return true;
			if (!(o instanceof ThemeEntry))
				return false;
			ThemeEntry that = (ThemeEntry) o;
			return name.equals(that.name) && path.equals(that.path);
		}

		@Override
		public int hashCode() {
			return Objects.hash(name, path);
		}

		@Override
		public String toString() {
			return name + " (" + path + ")";
		}
	}

	public static List<ThemeEntry> listAvailableThemes() {
		return listAvailableThemes(DEFAULT_THEMES_DIR);
	}

	public static List<ThemeEntry> listAvailableThemes(String baseDir) {
		String normalizedDir = baseDir.startsWith("/") ? baseDir.substring(1) : baseDir;
		if (!normalizedDir.endsWith("/")) {
			normalizedDir += "/";
		}

		URL dirUrl = EditorThemeManager.class.getResource(baseDir.startsWith("/") ? baseDir : "/" + baseDir);
		if (dirUrl == null) {
			return Collections.emptyList();
		}

		List<ThemeEntry> result = new ArrayList<>();
		try {
			String protocol = dirUrl.getProtocol();
			if ("file".equals(protocol)) {
				Path dirPath = Path.of(dirUrl.toURI());
				if (Files.isDirectory(dirPath)) {
					try (Stream<Path> stream = Files.list(dirPath)) {
						String prefix = "/" + normalizedDir;
						stream.filter(Files::isRegularFile)
							.map(p -> p.getFileName()
								.toString())
							.filter(fileName -> fileName.endsWith(".properties"))
							.map(fileName -> new ThemeEntry(resolveThemeName(prefix + fileName, fileName),
									prefix + fileName))
							.forEach(result::add);
					}
				}
			} else if ("jar".equals(protocol)) {
				JarURLConnection conn = (JarURLConnection) dirUrl.openConnection();
				try (JarFile jarFile = conn.getJarFile()) {
					Enumeration<JarEntry> entries = jarFile.entries();
					while (entries.hasMoreElements()) {
						String entryName = entries.nextElement()
							.getName();
						if (entryName.startsWith(normalizedDir) && entryName.endsWith(".properties")
								&& !entryName.substring(normalizedDir.length())
									.contains("/")) {
							String fileName = entryName.substring(normalizedDir.length());
							String resourcePath = "/" + normalizedDir + fileName;
							result.add(new ThemeEntry(resolveThemeName(resourcePath, fileName), resourcePath));
						}
					}
				}
			}
		} catch (Exception e) {
			Log.log(Log.DEBUG, EditorThemeManager.class, "Unable to list themes in " + baseDir, e);
		}

		result.sort(Comparator.comparing(ThemeEntry::name, String.CASE_INSENSITIVE_ORDER));
		return Collections.unmodifiableList(result);
	}

	private static String resolveThemeName(String resourcePath, String fileName) {
		try (InputStream in = EditorThemeManager.class.getResourceAsStream(resourcePath)) {
			if (in != null) {
				Properties props = new Properties();
				props.load(new InputStreamReader(in, StandardCharsets.UTF_8));
				String declaredName = props.getProperty("name");
				if (declaredName != null && !declaredName.isBlank()) {
					return declaredName.trim();
				}
			}
		} catch (IOException ignored) {
			// Repli sur le nom dérivé du fichier
		}
		return formatThemeLabel(fileName);
	}

	private static String formatThemeLabel(String fileName) {
		String base = fileName.endsWith(".properties")
				? fileName.substring(0, fileName.length() - ".properties".length())
				: fileName;
		String[] parts = base.split("[-_]+");
		StringBuilder sb = new StringBuilder();
		for (String part : parts) {
			if (!part.isEmpty()) {
				if (sb.length() > 0) {
					sb.append(' ');
				}
				sb.append(Character.toUpperCase(part.charAt(0)));
				if (part.length() > 1) {
					sb.append(part.substring(1));
				}
			}
		}
		return sb.toString();
	}

	public static EditorTheme getCurrentTheme() {
		String configuredPath = jEdit.getProperty(THEME_PROPERTY, DEFAULT_THEME_PATH);
		if (currentTheme == null || !configuredPath.equals(loadedThemePath)) {
			Font editorFont = jEdit.getFontProperty("view.font");
			String fontFamily = (editorFont != null) ? editorFont.getFamily() : "Monospaced";
			int fontSize = (editorFont != null) ? editorFont.getSize() : 13;

			try {
				currentTheme = loadThemeFromClasspath(configuredPath, fontFamily, fontSize);
				loadedThemePath = configuredPath;
			} catch (RuntimeException e) {
				if (currentTheme == null) {
					currentTheme = EditorTheme.createSampleDark(fontFamily, fontSize);
				}
			}
		}
		return currentTheme;
	}

	public static void applyTheme(EditorTheme theme) {
		applyTheme(theme, false);
	}

	public static void applyTheme(EditorTheme theme, boolean clearUserOverrides) {
		if (clearUserOverrides) {
			clearAllStyleOverrides();
		}
		currentTheme = theme;
		if (theme != null) {
			syncToJEditProperties(theme);
		}
	}

	// RCO : écrit directement les propriétés lues par SyntaxHiliteOptionPane /
	// jEdit
	public static void writeThemePropertiesDirectly(EditorTheme theme, boolean clearUserOverrides) {
		if (theme == null)
			return;

		if (clearUserOverrides) {
			clearAllStyleOverrides();
		}

		setDirectProperty("view.bgColor", toHex(theme.getBackground()));
		setDirectProperty("view.fgColor", toHex(theme.getForeground()));
		setDirectProperty("view.caretColor", toHex(theme.getCaretColor()));
		setDirectProperty("view.selectionColor", toHex(theme.getSelectionBackground()));
		setDirectProperty("view.lineHighlightColor", toHex(theme.getLineHighlightColor()));
		setDirectProperty("view.wrapGuideColor", toHex(theme.getWrapGuideColor()));
		setDirectProperty("view.eolMarkerColor", toHex(theme.getEolMarkerColor()));

		for (Map.Entry<Byte, SyntaxStyle> entry : theme.getTokenStyles()
			.entrySet()) {
			byte key = entry.getKey();
			SyntaxStyle style = entry.getValue();
			if (style == null)
				continue;

			String propName = foldKeyToProperty(key);
			System.err.println(propName);
			if (propName == null) {
				propName = tokenIdToProperty(key);
			}
			if (propName != null && !hasUserOverride(propName)) {
				String spec = formatStyleSpec(style);
				if (spec != null && !spec.isEmpty()) {
					jEdit.setProperty(propName, spec);
				}
			}
		}

		Color highlight = resolveStatusHighlight(theme);
		if (highlight != null) {
			setDirectProperty("view.status.highlight", toHex(highlight));
		}
	}

	private static void setDirectProperty(String propName, String value) {
		if (value == null || hasUserOverride(propName))
			return;
		jEdit.setProperty(propName, value);
	}

	public static boolean hasUserOverride(String propertyName) {
		return jEdit.getBooleanProperty(propertyName + USER_OVERRIDE_SUFFIX, false);
	}

	public static void setUserOverride(String propertyName, boolean overridden) {
		if (overridden) {
			jEdit.setBooleanProperty(propertyName + USER_OVERRIDE_SUFFIX, true);
		} else {
			jEdit.unsetProperty(propertyName + USER_OVERRIDE_SUFFIX);
		}
	}

	public static void clearAllStyleOverrides() {
		for (int i = 1; i < Token.ID_COUNT; i++) {
			String propName = tokenIdToProperty((byte) i);
			if (propName != null) {
				jEdit.unsetProperty(propName + USER_OVERRIDE_SUFFIX);
			}
		}
		for (int level = 0; level < 4; level++) {
			jEdit.unsetProperty("view.style.foldLine." + level + USER_OVERRIDE_SUFFIX);
		}
	}

	private static void syncToJEditProperties(EditorTheme theme) {
		setPropertyIfNotOverridden("view.bgColor", toHex(theme.getBackground()));
		setPropertyIfNotOverridden("view.fgColor", toHex(theme.getForeground()));
		setPropertyIfNotOverridden("view.caretColor", toHex(theme.getCaretColor()));
		setPropertyIfNotOverridden("view.selectionColor", toHex(theme.getSelectionBackground()));
		setPropertyIfNotOverridden("view.lineHighlightColor", toHex(theme.getLineHighlightColor()));
		setPropertyIfNotOverridden("view.wrapGuideColor", toHex(theme.getWrapGuideColor()));
		setPropertyIfNotOverridden("view.eolMarkerColor", toHex(theme.getEolMarkerColor()));

		for (Map.Entry<Byte, SyntaxStyle> entry : theme.getTokenStyles()
			.entrySet()) {
			byte key = entry.getKey();
			SyntaxStyle style = entry.getValue();
			if (style == null) {
				continue;
			}
			String propName = foldKeyToProperty(key);
			if (propName == null) {
				propName = tokenIdToProperty(key);
			}
			if (propName != null && !hasUserOverride(propName)) {
				String spec = formatStyleSpec(style);
				if (spec != null && !spec.isEmpty()) {
					jEdit.setProperty(propName, spec);
				}
			}
		}

		Color highlight = resolveStatusHighlight(theme);
		if (highlight != null) {
			setPropertyIfNotOverridden("view.status.highlight", toHex(highlight));
		}
	}

	private static void setPropertyIfNotOverridden(String propName, String value) {
		if (value == null || hasUserOverride(propName)) {
			return;
		}
		jEdit.setProperty(propName, value);
	}

	private static String formatStyleSpec(SyntaxStyle s) {
		StringBuilder spec = new StringBuilder();
		if (s.getForegroundColor() != null) {
			spec.append("color:")
				.append(toHex(s.getForegroundColor()));
		}
		if (s.getBackgroundColor() != null) {
			if (spec.length() > 0)
				spec.append(' ');
			spec.append("bgColor:")
				.append(toHex(s.getBackgroundColor()));
		}
		if (s.getFont() != null) {
			StringBuilder flags = new StringBuilder();
			if (s.getFont()
				.isBold())
				flags.append('b');
			if (s.getFont()
				.isItalic())
				flags.append('i');
			if (flags.length() > 0) {
				if (spec.length() > 0)
					spec.append(' ');
				spec.append("style:")
					.append(flags);
			}
		}
		return spec.toString();
	}

	private static String foldKeyToProperty(byte key) {
		switch (key) {
		case EditorTheme.FOLD_LINE_0:
			return "view.style.foldLine.0";
		case EditorTheme.FOLD_LINE_1:
			return "view.style.foldLine.1";
		case EditorTheme.FOLD_LINE_2:
			return "view.style.foldLine.2";
		case EditorTheme.FOLD_LINE_3:
			return "view.style.foldLine.3";
		default:
			return null;
		}
	}

	private static Color resolveStatusHighlight(EditorTheme theme) {
		if (theme.getLineHighlightColor() != null) {
			return theme.getLineHighlightColor();
		}
		Color bg = theme.getBackground();
		if (bg == null) {
			return null;
		}
		float factor = theme.isDark() ? 1.18f : 0.92f;
		int r = Math.min(255, Math.max(0, Math.round(bg.getRed() * factor)));
		int g = Math.min(255, Math.max(0, Math.round(bg.getGreen() * factor)));
		int b = Math.min(255, Math.max(0, Math.round(bg.getBlue() * factor)));
		return new Color(r, g, b);
	}

	private static String tokenIdToProperty(byte id) {
		switch (id) {
		case Token.COMMENT1:
			return "view.style.comment1";
		case Token.COMMENT2:
			return "view.style.comment2";
		case Token.COMMENT3:
			return "view.style.comment3";
		case Token.COMMENT4:
			return "view.style.comment4";
		case Token.DIGIT:
			return "view.style.digit";
		case Token.FUNCTION:
			return "view.style.function";
		case Token.INVALID:
			return "view.style.invalid";
		case Token.KEYWORD1:
			return "view.style.keyword1";
		case Token.KEYWORD2:
			return "view.style.keyword2";
		case Token.KEYWORD3:
			return "view.style.keyword3";
		case Token.KEYWORD4:
			return "view.style.keyword4";
		case Token.LABEL:
			return "view.style.label";
		case Token.LITERAL1:
			return "view.style.literal1";
		case Token.LITERAL2:
			return "view.style.literal2";
		case Token.LITERAL3:
			return "view.style.literal3";
		case Token.LITERAL4:
			return "view.style.literal4";
		case Token.MARKUP:
			return "view.style.markup";
		case Token.OPERATOR:
			return "view.style.operator";
		default:
			return null;
		}
	}

	private static String toHex(Color c) {
		if (c == null) {
			return null;
		}
		return String.format("#%06x", c.getRGB() & 0xFFFFFF);
	}

	public static EditorTheme loadThemeFromClasspath(String resourcePath, String baseFontFamily, int fontSize) {
		try (InputStream in = EditorThemeManager.class.getResourceAsStream(resourcePath)) {
			if (in == null) {
				throw new IllegalArgumentException("Theme resource not found: " + resourcePath);
			}
			Properties props = new Properties();
			props.load(new InputStreamReader(in, StandardCharsets.UTF_8));
			return loadThemeFromProperties(props, baseFontFamily, fontSize);
		} catch (IOException e) {
			throw new UncheckedIOException("Failed to load theme from " + resourcePath, e);
		}
	}

	public static EditorTheme loadThemeFromProperties(Properties props, String baseFontFamily, int fontSize) {
		String name = props.getProperty("name", "Unnamed Theme")
			.trim();
		boolean dark = Boolean.parseBoolean(props.getProperty("dark", "true")
			.trim());

		Font baseFont = new Font(baseFontFamily, Font.PLAIN, fontSize);
		EditorTheme.Builder builder = new EditorTheme.Builder(name).dark(dark);

		Color bg = parseHexColor(props.getProperty("background"));
		Color fg = parseHexColor(props.getProperty("foreground"));
		Color caret = parseHexColor(props.getProperty("caretColor"));
		Color selBg = parseHexColor(props.getProperty("selectionBackground"));
		Color selFg = parseHexColor(props.getProperty("selectionForeground"));
		Color lineHi = parseHexColor(props.getProperty("lineHighlightColor"));
		Color wrapGuide = parseHexColor(props.getProperty("wrapGuideColor"));
		Color eolMarker = parseHexColor(props.getProperty("eolMarkerColor"));

		if (bg != null)
			builder.background(bg);
		if (fg != null)
			builder.foreground(fg);
		if (caret != null)
			builder.caretColor(caret);
		if (selBg != null)
			builder.selectionBackground(selBg);
		builder.selectionForeground(selFg);
		if (lineHi != null)
			builder.lineHighlightColor(lineHi);
		if (wrapGuide != null)
			builder.wrapGuideColor(wrapGuide);
		if (eolMarker != null)
			builder.eolMarkerColor(eolMarker);

		registerTokenStyle(builder, props, "style.comment1", Token.COMMENT1, baseFont);
		registerTokenStyle(builder, props, "style.comment2", Token.COMMENT2, baseFont);
		registerTokenStyle(builder, props, "style.comment3", Token.COMMENT3, baseFont);
		registerTokenStyle(builder, props, "style.comment4", Token.COMMENT4, baseFont);
		registerTokenStyle(builder, props, "style.digit", Token.DIGIT, baseFont);
		registerTokenStyle(builder, props, "style.function", Token.FUNCTION, baseFont);
		registerTokenStyle(builder, props, "style.invalid", Token.INVALID, baseFont);
		registerTokenStyle(builder, props, "style.keyword1", Token.KEYWORD1, baseFont);
		registerTokenStyle(builder, props, "style.keyword2", Token.KEYWORD2, baseFont);
		registerTokenStyle(builder, props, "style.keyword3", Token.KEYWORD3, baseFont);
		registerTokenStyle(builder, props, "style.keyword4", Token.KEYWORD4, baseFont);
		registerTokenStyle(builder, props, "style.label", Token.LABEL, baseFont);
		registerTokenStyle(builder, props, "style.literal1", Token.LITERAL1, baseFont);
		registerTokenStyle(builder, props, "style.literal2", Token.LITERAL2, baseFont);
		registerTokenStyle(builder, props, "style.literal3", Token.LITERAL3, baseFont);
		registerTokenStyle(builder, props, "style.literal4", Token.LITERAL4, baseFont);
		registerTokenStyle(builder, props, "style.markup", Token.MARKUP, baseFont);
		registerTokenStyle(builder, props, "style.operator", Token.OPERATOR, baseFont);

		for (int level = 0; level < 4; level++) {
			registerFoldLineStyle(builder, props, "view.style.foldLine." + level, level, baseFont);
		}

		return builder.build();
	}

	private static void registerTokenStyle(EditorTheme.Builder builder, Properties props, String key, byte tokenId,
			Font baseFont) {
		SyntaxStyle style = parseSyntaxStyle(props.getProperty(key), baseFont);
		if (style != null) {
			builder.tokenStyle(tokenId, style);
		}
	}

	private static void registerFoldLineStyle(EditorTheme.Builder builder, Properties props, String key, int level,
			Font baseFont) {
		SyntaxStyle style = parseSyntaxStyle(props.getProperty(key), baseFont);
		if (style != null) {
			builder.foldLineStyle(level, style);
		}
	}

	private static SyntaxStyle parseSyntaxStyle(String raw, Font baseFont) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String[] parts = raw.split(",", -1);
		Color fg = parts.length > 0 ? parseHexColor(parts[0]) : null;
		Color bg = parts.length > 1 ? parseHexColor(parts[1]) : null;
		String styleFlags = parts.length > 2 ? parts[2].trim()
			.toLowerCase() : "";

		int fontStyle = Font.PLAIN;
		if (styleFlags.contains("b"))
			fontStyle |= Font.BOLD;
		if (styleFlags.contains("i"))
			fontStyle |= Font.ITALIC;

		if (fg != null) {
			return new SyntaxStyle(fg, bg, baseFont.deriveFont(fontStyle));
		}
		return null;
	}

	private static Color parseHexColor(String hex) {
		if (hex == null) {
			return null;
		}
		String cleaned = hex.trim();
		if (cleaned.isEmpty()) {
			return null;
		}
		if (cleaned.startsWith("#")) {
			cleaned = cleaned.substring(1);
		}
		if (cleaned.length() != 6) {
			return null;
		}
		return new Color(Integer.parseInt(cleaned, 16));
	}

	// RCO
	public static void refreshTextAreas() {
		org.gjt.sp.jedit.View[] views = jEdit.getViews();
		if (views == null)
			return;

		for (org.gjt.sp.jedit.View view : views) {
			if (view == null)
				continue;

			org.gjt.sp.jedit.textarea.JEditTextArea textArea = view.getTextArea();
			if (textArea != null) {
				textArea.revalidate();
				textArea.repaint();
				if (textArea.getPainter() != null) {
					textArea.getPainter()
						.revalidate();
					textArea.getPainter()
						.repaint();
				}
			}
		}
	}

	// RCO : applique exactement le même mapping de styles que
	// SyntaxHiliteOptionPane
	public static void applyResolvedStylesToJEdit(EditorTheme theme, boolean clearUserOverrides) {
		
		// 1. Dans AppearanceOptionPane.applySelectedTheme() après applyResolvedStylesToJEdit :
		System.err.println("[TRACE] after applyResolvedStylesToJEdit keyword1=" + jEdit.getProperty("view.style.keyword1"));


		
		if (theme == null)
			return;

		if (clearUserOverrides) {
			clearAllStyleOverrides();
		}

		for (int level = 0; level < 4; level++) {
			String propName = "view.style.foldLine." + level;
			SyntaxStyle style = theme.getFoldLineStyle(level);
			if (style != null && !hasUserOverride(propName)) {
				jEdit.setProperty(propName, org.gjt.sp.jedit.GUIUtilities.getStyleString(style));
			}
		}

		Map<Byte, SyntaxStyle> tokenStyles = theme.getTokenStyles();
		if (tokenStyles != null) {
			for (byte id = 1; id < Token.ID_COUNT; id++) {
				String propName = tokenIdToProperty(id);
				if (propName == null) {
					String tokenName = Token.tokenToString(id);
					if (tokenName != null && !tokenName.isEmpty() && !"NULL".equals(tokenName)) {
						propName = "view.style." + tokenName.toLowerCase();
					}
				}
				if (propName == null || hasUserOverride(propName))
					continue;

				SyntaxStyle style = tokenStyles.get(id);
				if (style != null) {
					jEdit.setProperty(propName, org.gjt.sp.jedit.GUIUtilities.getStyleString(style));
				}
			}
		}
	}
}