package org.gjt.sp.jedit.rco;

import org.gjt.sp.jedit.syntax.SyntaxStyle;
import org.gjt.sp.jedit.syntax.Token;

import java.awt.Color;
import java.awt.Font;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class EditorTheme {
	public static final byte FOLD_LINE_0 = -1;
	public static final byte FOLD_LINE_1 = -2;
	public static final byte FOLD_LINE_2 = -3;
	public static final byte FOLD_LINE_3 = -4;

	private final String name;
	private final boolean dark;

	// Zone de texte
	private final Color background;
	private final Color foreground;
	private final Color caretColor;
	private final Color selectionBackground;
	private final Color selectionForeground;
	private final Color lineHighlightColor;
	private final Color wrapGuideColor;
	private final Color eolMarkerColor;

	// Coloration syntaxique (par type de Token et lignes repliées)
	private final Map<Byte, SyntaxStyle> tokenStyles;

	private EditorTheme(Builder builder) {
		this.name = Objects.requireNonNull(builder.name);
		this.dark = builder.dark;
		this.background = Objects.requireNonNull(builder.background);
		this.foreground = Objects.requireNonNull(builder.foreground);
		this.caretColor = Objects.requireNonNull(builder.caretColor);
		this.selectionBackground = Objects.requireNonNull(builder.selectionBackground);
		this.selectionForeground = builder.selectionForeground;
		this.lineHighlightColor = Objects.requireNonNull(builder.lineHighlightColor);
		this.wrapGuideColor = Objects.requireNonNull(builder.wrapGuideColor);
		this.eolMarkerColor = Objects.requireNonNull(builder.eolMarkerColor);
		this.tokenStyles = Collections.unmodifiableMap(new HashMap<>(builder.tokenStyles));
	}

	public EditorTheme(String name, boolean dark, Color background, Color foreground, Color caretColor,
			Color selectionBackground, Color selectionForeground, Color lineHighlightColor, Color wrapGuideColor,
			Color eolMarkerColor, Map<Byte, SyntaxStyle> tokenStyles) {
		this.name = name;
		this.dark = dark;
		this.background = background;
		this.foreground = foreground;
		this.caretColor = caretColor;
		this.selectionBackground = selectionBackground;
		this.selectionForeground = selectionForeground;
		this.lineHighlightColor = lineHighlightColor;
		this.wrapGuideColor = wrapGuideColor;
		this.eolMarkerColor = eolMarkerColor;
		this.tokenStyles = Map.copyOf(tokenStyles);
	}

	public String getName() {
		return name;
	}

	public boolean isDark() {
		return dark;
	}

	public Color getBackground() {
		return background;
	}

	public Color getForeground() {
		return foreground;
	}

	public Color getCaretColor() {
		return caretColor;
	}

	public Color getSelectionBackground() {
		return selectionBackground;
	}

	public Color getSelectionForeground() {
		return selectionForeground;
	}

	public Color getLineHighlightColor() {
		return lineHighlightColor;
	}

	public Color getWrapGuideColor() {
		return wrapGuideColor;
	}

	public Color getEolMarkerColor() {
		return eolMarkerColor;
	}

	public SyntaxStyle getStyle(byte tokenId) {
		return tokenStyles.get(tokenId);
	}

	public SyntaxStyle getFoldLineStyle(int level) {
		byte key = Builder.foldLevelKey(level);
		return key != 0 ? tokenStyles.get(key) : null;
	}

	public Map<Byte, SyntaxStyle> getTokenStyles() {
		return tokenStyles;
	}

	public static final class Builder {
		private final String name;
		private boolean dark = true;
		private Color background = new Color(0x1D, 0x20, 0x21);
		private Color foreground = new Color(0xEB, 0xDB, 0xB2);
		private Color caretColor = new Color(0xEB, 0xDB, 0xB2);
		private Color selectionBackground = new Color(0x3C, 0x38, 0x36);
		private Color selectionForeground = null;
		private Color lineHighlightColor = new Color(0x28, 0x28, 0x28);
		private Color wrapGuideColor = new Color(0x3C, 0x38, 0x36);
		private Color eolMarkerColor = new Color(0x66, 0x5C, 0x54);
		private final Map<Byte, SyntaxStyle> tokenStyles = new HashMap<>();

		public Builder(String name) {
			this.name = name;
		}

		public Builder dark(boolean dark) {
			this.dark = dark;
			return this;
		}

		public Builder background(Color c) {
			this.background = c;
			return this;
		}

		public Builder foreground(Color c) {
			this.foreground = c;
			return this;
		}

		public Builder caretColor(Color c) {
			this.caretColor = c;
			return this;
		}

		public Builder selectionBackground(Color c) {
			this.selectionBackground = c;
			return this;
		}

		public Builder selectionForeground(Color c) {
			this.selectionForeground = c;
			return this;
		}

		public Builder lineHighlightColor(Color c) {
			this.lineHighlightColor = c;
			return this;
		}

		public Builder wrapGuideColor(Color c) {
			this.wrapGuideColor = c;
			return this;
		}

		public Builder eolMarkerColor(Color c) {
			this.eolMarkerColor = c;
			return this;
		}

		public Builder tokenStyle(byte tokenId, SyntaxStyle style) {
			if (style != null)
				this.tokenStyles.put(tokenId, style);
			return this;
		}

		public Builder foldLineStyle(int level, SyntaxStyle style) {
			byte key = foldLevelKey(level);
			if (key != 0 && style != null) {
				this.tokenStyles.put(key, style);
			}
			return this;
		}

		public static byte foldLevelKey(int level) {
			switch (level) {
			case 0:
				return FOLD_LINE_0;
			case 1:
				return FOLD_LINE_1;
			case 2:
				return FOLD_LINE_2;
			case 3:
				return FOLD_LINE_3;
			default:
				return 0;
			}
		}

		public EditorTheme build() {
			return new EditorTheme(this);
		}
	}

	public static EditorTheme createSampleDark(String baseFontFamily, int fontSize) {
		Font baseFont = new Font(baseFontFamily, Font.PLAIN, fontSize);
		Font boldFont = baseFont.deriveFont(Font.BOLD);
		Font italicFont = baseFont.deriveFont(Font.ITALIC);

		return new Builder("DarkScheme").dark(true)
			.tokenStyle(Token.COMMENT1, new SyntaxStyle(new Color(0x92, 0x83, 0x74), null, italicFont))
			.tokenStyle(Token.COMMENT2, new SyntaxStyle(new Color(0x92, 0x83, 0x74), null, italicFont))
			.tokenStyle(Token.KEYWORD1, new SyntaxStyle(new Color(0xFB, 0x49, 0x34), null, boldFont))
			.tokenStyle(Token.KEYWORD2, new SyntaxStyle(new Color(0x83, 0xA5, 0x98), null, baseFont))
			.tokenStyle(Token.KEYWORD3, new SyntaxStyle(new Color(0xFA, 0xBD, 0x2F), null, baseFont))
			.tokenStyle(Token.KEYWORD4, new SyntaxStyle(new Color(0xFE, 0x80, 0x19), null, baseFont))
			.tokenStyle(Token.LITERAL1, new SyntaxStyle(new Color(0xB8, 0xBB, 0x26), null, baseFont))
			.tokenStyle(Token.LITERAL2, new SyntaxStyle(new Color(0xB8, 0xBB, 0x26), null, baseFont))
			.tokenStyle(Token.DIGIT, new SyntaxStyle(new Color(0xD3, 0x86, 0x9B), null, baseFont))
			.tokenStyle(Token.FUNCTION, new SyntaxStyle(new Color(0x8E, 0xC0, 0x7C), null, baseFont))
			.tokenStyle(Token.OPERATOR, new SyntaxStyle(new Color(0xFE, 0x80, 0x19), null, baseFont))
			.tokenStyle(Token.INVALID,
					new SyntaxStyle(new Color(0xFB, 0x49, 0x34), new Color(0x3C, 0x1F, 0x1E), boldFont))
			.build();
	}
}