package org.rodoco.jedit.plugins.povray;

import java.awt.Container;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.gjt.sp.jedit.textarea.JEditTextArea;

public final class PovrayCodeFormatter {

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

		String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
		StringBuilder out = new StringBuilder(normalized.length() + 128);

		int indentLevel = 0;
		boolean atLineStart = true;
		boolean afterOpenBrace = false;
		boolean inString = false;
		boolean inLineComment = false;
		boolean inBlockComment = false;

		int len = normalized.length();
		for (int i = 0; i < len; i++) {
			char c = normalized.charAt(i);
			char next = (i + 1 < len) ? normalized.charAt(i + 1) : '\0';
			char prev = (i > 0) ? normalized.charAt(i - 1) : '\0';

			if (inLineComment) {
				out.append(c);
				if (c == '\n') {
					inLineComment = false;
					atLineStart = true;
				}
				continue;
			}

			if (inBlockComment) {
				out.append(c);
				if (c == '*' && next == '/') {
					out.append('/');
					i++;
					inBlockComment = false;
				} else if (c == '\n') {
					atLineStart = true;
				}
				continue;
			}

			if (inString) {
				out.append(c);
				if (c == '\\' && next != '\0') {
					out.append(next);
					i++;
				} else if (c == '"') {
					inString = false;
				}
				continue;
			}

			if (atLineStart) {
				if (c == ' ' || c == '\t') {
					continue;
				}
				if (c == '\n') {
					if (afterOpenBrace) {
						continue;
					}
					out.append('\n');
					continue;
				}
				afterOpenBrace = false;
				int lineIndent = (c == '}') ? Math.max(0, indentLevel - 1) : indentLevel;
				appendTabs(out, lineIndent);
				atLineStart = false;
			}

			if (!isWhitespace(c)) {
				afterOpenBrace = false;
			}

			if (c == '"') {
				inString = true;
				out.append(c);
				continue;
			}

			if (c == '/' && next == '/') {
				ensureSpaceBeforeIfNeeded(out);
				out.append("//");
				i++;
				inLineComment = true;
				continue;
			}

			if (c == '/' && next == '*') {
				ensureSpaceBeforeIfNeeded(out);
				out.append("/*");
				i++;
				inBlockComment = true;
				continue;
			}

			if (c == '\n') {
				trimTrailingHorizontalSpace(out);
				out.append('\n');
				atLineStart = true;
				continue;
			}

			if (c == ' ' || c == '\t') {
				collapseHorizontalWhitespace(out, next);
				continue;
			}

			if (c == '(') {
				trimTrailingHorizontalSpace(out);
				out.append('(');
				continue;
			}

			if (c == ')') {
				trimTrailingHorizontalSpace(out);
				out.append(')');
				char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
				if (nextNonSpace != '\0' && nextNonSpace != '\n' && nextNonSpace != ',' && nextNonSpace != ';'
						&& nextNonSpace != ')' && nextNonSpace != ']' && nextNonSpace != '}') {
					out.append(' ');
				}
				continue;
			}

			if (c == '[') {
				ensureSingleSpaceBefore(out);
				out.append('[');
				char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
				if (nextNonSpace != '\0' && nextNonSpace != '\n' && nextNonSpace != ']') {
					out.append(' ');
				}
				continue;
			}

			if (c == ']') {
				trimTrailingHorizontalSpace(out);
				if (out.length() > 0) {
					char last = out.charAt(out.length() - 1);
					if (last != '[' && last != '\n' && last != '\t' && last != ' ') {
						out.append(' ');
					}
				}
				out.append(']');
				char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
				if (nextNonSpace != '\0' && nextNonSpace != '\n' && nextNonSpace != ',' && nextNonSpace != ';'
						&& nextNonSpace != ']' && nextNonSpace != '}') {
					out.append(' ');
				}
				continue;
			}

			if (c == '<') {
				if (next == '=') {
					ensureSingleSpaceBefore(out);
					out.append("<=");
					char nextNonSpace = nextNonHorizontalChar(normalized, i + 2);
					if (nextNonSpace != '\0' && nextNonSpace != '\n') {
						out.append(' ');
					}
					i++;
					continue;
				}
				ensureSpaceBeforeAngleOpen(out);
				out.append('<');
				continue;
			}

			if (c == '>') {
				if (next == '=') {
					ensureSingleSpaceBefore(out);
					out.append(">=");
					char nextNonSpace = nextNonHorizontalChar(normalized, i + 2);
					if (nextNonSpace != '\0' && nextNonSpace != '\n') {
						out.append(' ');
					}
					i++;
					continue;
				}
				trimTrailingSpaceBeforePunctuation(out);
				out.append('>');
				continue;
			}

			if (c == '{') {
				indentLevel++;
				trimTrailingHorizontalSpace(out);
				if (out.length() > 0 && !isWhitespace(out.charAt(out.length() - 1))) {
					out.append(' ');
				}
				out.append("{\n");
				atLineStart = true;
				afterOpenBrace = true;
				continue;
			}

			if (c == '}') {
				indentLevel = Math.max(0, indentLevel - 1);
				trimTrailingHorizontalSpace(out);
				if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
					out.append('\n');
				}
				appendTabs(out, indentLevel);
				out.append('}');
				if (next != '\0' && next != '\n' && next != ';' && next != ',') {
					out.append('\n');
					atLineStart = true;
				}
				continue;
			}

			if (c == ';') {
				trimTrailingSpaceBeforePunctuation(out);
				out.append(';');
				continue;
			}

			if (c == ',') {
				trimTrailingSpaceBeforePunctuation(out);
				out.append(',');
				char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
				if (nextNonSpace != '\0' && nextNonSpace != '\n') {
					out.append(' ');
				}
				continue;
			}

			if (c == '=' && next != '=' && prev != '!' && prev != '<' && prev != '>' && prev != '=') {
				ensureSingleSpaceBefore(out);
				out.append('=');
				char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
				if (nextNonSpace != '\0' && nextNonSpace != '\n') {
					out.append(' ');
				}
				continue;
			}

			if (c == '+' || c == '-' || c == '*' || c == '/') {
				if (!isCommentOrDoubledOperator(c, next)) {
					ensureSingleSpaceBefore(out);
					out.append(c);
					char nextNonSpace = nextNonHorizontalChar(normalized, i + 1);
					if (nextNonSpace != '\0' && nextNonSpace != '\n') {
						out.append(' ');
					}
					continue;
				}
			}

			out.append(c);
		}

		return out.toString().trim() + "\n";
	}

	private static boolean isCommentOrDoubledOperator(char op, char next) {
		if (op == '/' && (next == '/' || next == '*')) {
			return true;
		}
		if ((op == '+' || op == '-') && next == op) {
			return true;
		}
		return false;
	}

	private static void ensureSingleSpaceBefore(StringBuilder out) {
		while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') {
			out.deleteCharAt(out.length() - 1);
		}
		if (out.length() == 0) {
			return;
		}
		char last = out.charAt(out.length() - 1);
		if (last != '\n' && last != '\t' && last != ' ' && last != '(') {
			out.append(' ');
		}
	}

	private static void ensureSpaceBeforeAngleOpen(StringBuilder out) {
		if (out.length() == 0) {
			return;
		}
		char last = out.charAt(out.length() - 1);
		if (last != ' ' && last != '\t' && last != '\n' && last != '(') {
			out.append(' ');
		}
	}

	private static char nextNonHorizontalChar(String s, int startIndex) {
		for (int idx = startIndex; idx < s.length(); idx++) {
			char ch = s.charAt(idx);
			if (ch != ' ' && ch != '\t') {
				return ch;
			}
		}
		return '\0';
	}

	private static void collapseHorizontalWhitespace(StringBuilder out, char nextChar) {
		if (out.length() == 0) {
			return;
		}
		char last = out.charAt(out.length() - 1);
		if (last == '\n' || last == '\t' || last == ' ') {
			return;
		}
		if (nextChar == ';' || nextChar == ',' || nextChar == '}' || nextChar == '>' || nextChar == ']'
				|| nextChar == ')') {
			return;
		}
		if (last == '(') {
			return;
		}
		out.append(' ');
	}

	private static void ensureSpaceBeforeIfNeeded(StringBuilder out) {
		if (out.length() == 0) {
			return;
		}
		char last = out.charAt(out.length() - 1);
		if (last != '\n' && last != '\t' && last != ' ') {
			out.append(' ');
		}
	}

	private static void trimTrailingHorizontalSpace(StringBuilder out) {
		while (out.length() > 0) {
			char last = out.charAt(out.length() - 1);
			if (last == ' ' || last == '\t') {
				out.deleteCharAt(out.length() - 1);
			} else {
				break;
			}
		}
	}

	private static void trimTrailingSpaceBeforePunctuation(StringBuilder out) {
		while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') {
			out.deleteCharAt(out.length() - 1);
		}
	}

	private static void appendTabs(StringBuilder out, int count) {
		for (int i = 0; i < count; i++) {
			out.append('\t');
		}
	}

	private static boolean isWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == '\r';
	}
}