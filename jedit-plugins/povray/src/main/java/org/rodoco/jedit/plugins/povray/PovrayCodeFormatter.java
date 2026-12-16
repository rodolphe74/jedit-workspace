package org.rodoco.jedit.plugins.povray;

import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.gjt.sp.jedit.textarea.JEditTextArea;

public final class PovrayCodeFormatter {

	private static final String DEFAULT_INDENT = "\t";

	private PovrayCodeFormatter() {
	}

	public static void formatCurrentBuffer(View view) {
		if (view == null) {
			return;
		}
		JEditTextArea textArea = view.getTextArea();
		if (textArea == null) {
			return;
		}
		JEditBuffer buffer = textArea.getBuffer();
		if (buffer == null || !buffer.isEditable()) {
			return;
		}

		String original = buffer.getText(0, buffer.getLength());
		String formatted = formatCode(original);
		if (formatted.equals(original)) {
			return;
		}

		int caret = Math.min(textArea.getCaretPosition(), formatted.length());
		buffer.beginCompoundEdit();
		try {
			buffer.remove(0, buffer.getLength());
			buffer.insert(0, formatted);
			textArea.moveCaretPosition(caret);
		} finally {
			buffer.endCompoundEdit();
		}

		Container parent = textArea.getParent();
		if (parent != null) {
			textArea.requestFocusInWindow();
		}
	}

	public static String formatCode(String source) {
		if (source == null || source.isEmpty()) {
			return "";
		}

		String normalized = source.replace("\r\n", "\n")
			.replace('\r', '\n');

		List<Token> tokens = tokenize(normalized);
		FormatterEngine engine = new FormatterEngine(DEFAULT_INDENT);
		engine.format(tokens);

		String result = engine.getOutput()
			.trim();
		return result.isEmpty() ? "" : result + "\n";
	}

	private enum TokenType {
		HASH_DIRECTIVE, LBRACE, RBRACE, LPAREN, RPAREN, LBRACK, RBRACK, LT, GT, CMP, ASSIGN, COMMA, SEMI, PLUS, MINUS,
		STAR, SLASH, DOT, WORD, NUMBER, STRING, LINE_COMMENT, BLOCK_COMMENT, NL, BLANK_NL
	}

	private static final class Token {
		final TokenType type;
		final String text;

		Token(TokenType type, String text) {
			this.type = type;
			this.text = text;
		}
	}

	private static List<Token> tokenize(String src) {
		List<Token> tokens = new ArrayList<Token>();
		int len = src.length();
		int i = 0;

		while (i < len) {
			char c = src.charAt(i);

			if (c == '\n') {
				int nlCount = 0;
				while (i < len && src.charAt(i) == '\n') {
					nlCount++;
					i++;
				}
				tokens.add(new Token(TokenType.NL, "\n"));
				if (nlCount >= 2) {
					tokens.add(new Token(TokenType.BLANK_NL, "\n"));
				}
				continue;
			}

			if (c == ' ' || c == '\t') {
				i++;
				continue;
			}

			if (c == '/' && i + 1 < len && src.charAt(i + 1) == '/') {
				int start = i;
				i += 2;
				while (i < len && src.charAt(i) != '\n') {
					i++;
				}
				tokens.add(new Token(TokenType.LINE_COMMENT, src.substring(start, i)));
				continue;
			}

			if (c == '/' && i + 1 < len && src.charAt(i + 1) == '*') {
				int start = i;
				i += 2;
				while (i + 1 < len && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
					i++;
				}
				if (i + 1 < len) {
					i += 2;
				} else {
					i = len;
				}
				tokens.add(new Token(TokenType.BLOCK_COMMENT, src.substring(start, i)));
				continue;
			}

			if (c == '"') {
				int start = i;
				i++;
				while (i < len) {
					char sc = src.charAt(i);
					if (sc == '\\' && i + 1 < len) {
						i += 2;
						continue;
					}
					if (sc == '"' || sc == '\n') {
						if (sc == '"') {
							i++;
						}
						break;
					}
					i++;
				}
				tokens.add(new Token(TokenType.STRING, src.substring(start, i)));
				continue;
			}

			if (c == '#') {
				int start = i;
				i++;
				if (i < len && isIdentStart(src.charAt(i))) {
					i++;
					while (i < len && isIdentPart(src.charAt(i))) {
						i++;
					}
				}
				tokens.add(new Token(TokenType.HASH_DIRECTIVE, src.substring(start, i)));
				continue;
			}

			if (isIdentStart(c)) {
				int start = i;
				i++;
				while (i < len && isIdentPart(src.charAt(i))) {
					i++;
				}
				tokens.add(new Token(TokenType.WORD, src.substring(start, i)));
				continue;
			}

			if (Character.isDigit(c)) {
				int start = i;
				i++;
				while (i < len && Character.isDigit(src.charAt(i))) {
					i++;
				}
				if (i < len && src.charAt(i) == '.') {
					i++;
					while (i < len && Character.isDigit(src.charAt(i))) {
						i++;
					}
				}
				if (i < len && (src.charAt(i) == 'e' || src.charAt(i) == 'E')) {
					int expPos = i + 1;
					if (expPos < len && (src.charAt(expPos) == '+' || src.charAt(expPos) == '-')) {
						expPos++;
					}
					if (expPos < len && Character.isDigit(src.charAt(expPos))) {
						i = expPos + 1;
						while (i < len && Character.isDigit(src.charAt(i))) {
							i++;
						}
					}
				}
				tokens.add(new Token(TokenType.NUMBER, src.substring(start, i)));
				continue;
			}

			if (c == '.' && i + 1 < len && Character.isDigit(src.charAt(i + 1))) {
				int start = i;
				i++;
				while (i < len && Character.isDigit(src.charAt(i))) {
					i++;
				}
				if (i < len && (src.charAt(i) == 'e' || src.charAt(i) == 'E')) {
					int expPos = i + 1;
					if (expPos < len && (src.charAt(expPos) == '+' || src.charAt(expPos) == '-')) {
						expPos++;
					}
					if (expPos < len && Character.isDigit(src.charAt(expPos))) {
						i = expPos + 1;
						while (i < len && Character.isDigit(src.charAt(i))) {
							i++;
						}
					}
				}
				tokens.add(new Token(TokenType.NUMBER, src.substring(start, i)));
				continue;
			}

			if ((c == '<' || c == '>' || c == '!' || c == '=') && i + 1 < len && src.charAt(i + 1) == '=') {
				tokens.add(new Token(TokenType.CMP, src.substring(i, i + 2)));
				i += 2;
				continue;
			}

			switch (c) {
			case '{':
				tokens.add(new Token(TokenType.LBRACE, "{"));
				break;
			case '}':
				tokens.add(new Token(TokenType.RBRACE, "}"));
				break;
			case '(':
				tokens.add(new Token(TokenType.LPAREN, "("));
				break;
			case ')':
				tokens.add(new Token(TokenType.RPAREN, ")"));
				break;
			case '[':
				tokens.add(new Token(TokenType.LBRACK, "["));
				break;
			case ']':
				tokens.add(new Token(TokenType.RBRACK, "]"));
				break;
			case '<':
				tokens.add(new Token(TokenType.LT, "<"));
				break;
			case '>':
				tokens.add(new Token(TokenType.GT, ">"));
				break;
			case '=':
				tokens.add(new Token(TokenType.ASSIGN, "="));
				break;
			case ',':
				tokens.add(new Token(TokenType.COMMA, ","));
				break;
			case ';':
				tokens.add(new Token(TokenType.SEMI, ";"));
				break;
			case '+':
				tokens.add(new Token(TokenType.PLUS, "+"));
				break;
			case '-':
				tokens.add(new Token(TokenType.MINUS, "-"));
				break;
			case '*':
				tokens.add(new Token(TokenType.STAR, "*"));
				break;
			case '/':
				tokens.add(new Token(TokenType.SLASH, "/"));
				break;
			case '.':
				tokens.add(new Token(TokenType.DOT, "."));
				break;
			default:
				tokens.add(new Token(TokenType.WORD, String.valueOf(c)));
				break;
			}
			i++;
		}

		return tokens;
	}

	private static boolean isIdentStart(char c) {
		return Character.isLetter(c) || c == '_';
	}

	private static boolean isIdentPart(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	private static final class FormatterEngine {

		private final StringBuilder out = new StringBuilder();
		private final String indentUnit;
		private int indentLevel = 0;
		private int braceDepth = 0;
		private int directiveDepth = 0;
		private boolean atLineStart = true;
		private boolean needSpaceBefore = false;
		private boolean inDirectiveLine = false;
		private String currentDirective = "";
		private TokenType lastTokenType = null;

		private FormatterEngine(String indentUnit) {
			this.indentUnit = indentUnit;
		}

		private String getOutput() {
			return out.toString();
		}

		private void syncIndentLevel() {
			indentLevel = Math.max(0, braceDepth + directiveDepth);
		}

		private void format(List<Token> tokens) {
			int count = tokens.size();
			for (int idx = 0; idx < count; idx++) {
				Token tok = tokens.get(idx);
				Token next = (idx + 1 < count) ? tokens.get(idx + 1) : null;
				handleToken(tok, next, idx, tokens);
			}
			ensureNewlineIfNeeded();
		}

		private void ensureIndent() {
			if (atLineStart) {
				for (int i = 0; i < indentLevel; i++) {
					out.append(indentUnit);
				}
				atLineStart = false;
				needSpaceBefore = false;
			}
		}

		private void emit(String text, TokenType type) {
			ensureIndent();
			if (needSpaceBefore && !text.isEmpty() && !isTightAfter(text, type)) {
				out.append(' ');
			}
			out.append(text);
			needSpaceBefore = needsSpaceAfter(text, type);
			lastTokenType = type;
		}

		private void emitNoSpace(String text, TokenType type) {
			ensureIndent();
			out.append(text);
			needSpaceBefore = false;
			lastTokenType = type;
		}

		private void newline() {
			out.append('\n');
			atLineStart = true;
			needSpaceBefore = false;
			lastTokenType = TokenType.NL;
		}

		private void ensureNewlineIfNeeded() {
			if (!atLineStart) {
				newline();
			}
		}

		private void ensureBlankLineBefore() {
			if (out.length() == 0) {
				return;
			}
			ensureNewlineIfNeeded();
			int len = out.length();
			if (len < 2 || !(out.charAt(len - 1) == '\n' && out.charAt(len - 2) == '\n')) {
				out.append('\n');
			}
			atLineStart = true;
			needSpaceBefore = false;
		}

		private boolean isUnarySign(TokenType type) {
			if (type != TokenType.PLUS && type != TokenType.MINUS) {
				return false;
			}
			return out.length() == 0 || lastTokenType == TokenType.NL || lastTokenType == TokenType.BLANK_NL
					|| lastTokenType == TokenType.LPAREN || lastTokenType == TokenType.LBRACK
					|| lastTokenType == TokenType.LBRACE || lastTokenType == TokenType.LT
					|| lastTokenType == TokenType.COMMA || lastTokenType == TokenType.SEMI
					|| lastTokenType == TokenType.ASSIGN || lastTokenType == TokenType.CMP
					|| lastTokenType == TokenType.PLUS || lastTokenType == TokenType.MINUS
					|| lastTokenType == TokenType.STAR || lastTokenType == TokenType.SLASH;
		}

		private boolean isTightAfter(String text, TokenType type) {
			if (text.equals(",") || text.equals(";") || text.equals(")") || text.equals("]") || text.equals(".")) {
				return true;
			}
			if (lastTokenType == TokenType.DOT) {
				return true;
			}
			return type == TokenType.GT && lastTokenType != TokenType.LT;
		}

		private boolean needsSpaceAfter(String text, TokenType type) {
			if (isUnarySign(type)) {
				return false;
			}
			if (type == TokenType.WORD || type == TokenType.NUMBER) {
				return true;
			}
			return text.equals(",") || text.equals("=") || text.equals("+") || text.equals("-") || text.equals("*")
					|| text.equals("/") || text.equals("<") || text.equals(">") || text.equals("<=")
					|| text.equals(">=") || text.equals("!=") || text.equals("==");
		}

		private boolean isBlockOpeningDirective(String lower) {
			return "#if".equals(lower) || "#ifdef".equals(lower) || "#ifndef".equals(lower) || "#switch".equals(lower)
					|| "#while".equals(lower) || "#for".equals(lower) || "#macro".equals(lower);
		}

		private boolean isVectorOpeningAt(int index, List<Token> tokens) {
			if (index < 0 || index >= tokens.size() || tokens.get(index).type != TokenType.LT) {
				return false;
			}
			int depth = 0;
			int commas = 0;
			for (int i = index + 1; i < tokens.size(); i++) {
				TokenType t = tokens.get(i).type;
				if (t == TokenType.NL || t == TokenType.BLANK_NL || t == TokenType.LINE_COMMENT
						|| t == TokenType.BLOCK_COMMENT) {
					continue;
				}
				if (t == TokenType.LT) {
					depth++;
				} else if (t == TokenType.GT) {
					if (depth == 0) {
						return commas >= 1;
					}
					depth--;
				} else if (t == TokenType.COMMA && depth == 0) {
					commas++;
				} else if (t == TokenType.SEMI || t == TokenType.LBRACE || t == TokenType.RBRACE) {
					return false;
				}
			}
			return false;
		}

		private boolean nextIsVectorOpening(int currentIndex, List<Token> tokens) {
			for (int i = currentIndex + 1; i < tokens.size(); i++) {
				TokenType t = tokens.get(i).type;
				if (t == TokenType.NL || t == TokenType.BLANK_NL || t == TokenType.LINE_COMMENT
						|| t == TokenType.BLOCK_COMMENT) {
					continue;
				}
				return t == TokenType.LT && isVectorOpeningAt(i, tokens);
			}
			return false;
		}

		private void handleToken(Token tok, Token next, int idx, List<Token> tokens) {
			TokenType type = tok.type;
			String text = tok.text;

			if (type == TokenType.NL) {
				if (inDirectiveLine) {
					boolean hasBraceOnLine = (next != null && next.type == TokenType.LBRACE);
					if (!hasBraceOnLine) {
						inDirectiveLine = false;
						currentDirective = "";
						ensureNewlineIfNeeded();
					}
				}
				return;
			}

			if (type == TokenType.BLANK_NL) {
				if (!inDirectiveLine && out.length() > 0) {
					ensureBlankLineBefore();
					lastTokenType = TokenType.BLANK_NL;
				}
				return;
			}

			if (type == TokenType.HASH_DIRECTIVE) {
				String lower = text.toLowerCase();
				inDirectiveLine = false;
				currentDirective = "";

				if ("#end".equals(lower)) {
					directiveDepth = Math.max(0, directiveDepth - 1);
					syncIndentLevel();
					ensureNewlineIfNeeded();
				} else if ("#else".equals(lower) || "#case".equals(lower) || "#range".equals(lower)) {
					int savedDepth = directiveDepth;
					directiveDepth = Math.max(0, directiveDepth - 1);
					syncIndentLevel();
					ensureNewlineIfNeeded();
					emit(text, type);
					directiveDepth = savedDepth;
					syncIndentLevel();
					needSpaceBefore = true;
					inDirectiveLine = true;
					currentDirective = lower;
					return;
				} else if (isBlockOpeningDirective(lower)) {
					ensureNewlineIfNeeded();
					emit(text, type);
					directiveDepth++;
					syncIndentLevel();
					needSpaceBefore = true;
					inDirectiveLine = true;
					currentDirective = lower;
					return;
				} else {
					if (braceDepth == 0 && ("#declare".equals(lower) || "#local".equals(lower))) {
						indentLevel = 0;
					} else {
						syncIndentLevel();
					}
					ensureNewlineIfNeeded();
				}

				emit(text, type);
				needSpaceBefore = true;
				inDirectiveLine = true;
				currentDirective = lower;
				return;
			}

			if (type == TokenType.LBRACE) {
				inDirectiveLine = false;
				currentDirective = "";
				ensureIndent();
				if (needSpaceBefore) {
					out.append(' ');
				}
				out.append('{');
				braceDepth++;
				syncIndentLevel();
				newline();
				lastTokenType = type;
				return;
			}

			if (type == TokenType.RBRACE) {
				inDirectiveLine = false;
				currentDirective = "";
				braceDepth = Math.max(0, braceDepth - 1);
				syncIndentLevel();
				ensureNewlineIfNeeded();
				ensureIndent();
				out.append('}');
				newline();
				lastTokenType = type;
				return;
			}

			if (type == TokenType.LBRACK) {
				ensureIndent();
				if (!atLineStart && needSpaceBefore) {
					out.append(' ');
				}
				out.append('[');
				needSpaceBefore = false;
				lastTokenType = type;
				return;
			}

			if (type == TokenType.RBRACK) {
				emitNoSpace("]", type);
				newline();
				return;
			}

			if (type == TokenType.LINE_COMMENT || type == TokenType.BLOCK_COMMENT) {
				inDirectiveLine = false;
				currentDirective = "";
				if (!atLineStart) {
					out.append("  ");
				}
				ensureIndent();
				out.append(text);
				newline();
				lastTokenType = type;
				return;
			}

			if (type == TokenType.SEMI) {
				inDirectiveLine = false;
				currentDirective = "";
				emitNoSpace(";", type);
				newline();
				return;
			}

			if (type == TokenType.DOT) {
				emitNoSpace(".", type);
				needSpaceBefore = false;
				return;
			}

			if (type == TokenType.LPAREN) {
				if (lastTokenType == TokenType.WORD) {
					emitNoSpace("(", type);
				} else {
					emit("(", type);
				}
				needSpaceBefore = false;
				return;
			}

			if (type == TokenType.RPAREN) {
				emitNoSpace(")", type);
				needSpaceBefore = true;
				return;
			}

			if (type == TokenType.COMMA) {
				emitNoSpace(",", type);
				if (nextIsVectorOpening(idx, tokens)) {
					newline();
				} else {
					needSpaceBefore = true;
				}
				return;
			}

			if (type == TokenType.LT && isVectorOpeningAt(idx, tokens)) {
				ensureIndent();
				if (!atLineStart && needSpaceBefore) {
					out.append(' ');
				}
				out.append('<');
				needSpaceBefore = false;
				lastTokenType = type;
				return;
			}

			if (type == TokenType.GT && lastTokenType != TokenType.LT) {
				emitNoSpace(">", type);
				needSpaceBefore = true;
				return;
			}

			if (type == TokenType.STRING) {
				emit(text, type);
				if (inDirectiveLine && "#include".equals(currentDirective)) {
					inDirectiveLine = false;
					currentDirective = "";
					ensureNewlineIfNeeded();
				}
				return;
			}

			emit(text, type);
		}
	}
}