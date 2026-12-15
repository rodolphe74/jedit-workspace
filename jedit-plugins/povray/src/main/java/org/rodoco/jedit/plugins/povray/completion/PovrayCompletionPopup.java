package org.rodoco.jedit.plugins.povray.completion;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import org.gjt.sp.jedit.Buffer;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.gjt.sp.jedit.textarea.JEditTextArea;
import org.gjt.sp.util.Log;
import org.rodoco.jedit.plugins.povray.completion.PovraySnippets.SnippetEntry;

public class PovrayCompletionPopup {
	private static final int MIN_AUTO_PREFIX_LENGTH = 2;
	private static final int MAX_VISIBLE_MATCHES = 30;
	private static final int MAX_SNIPPET_MATCHES = 30;
	private static final int EXTRA_HORIZONTAL_GAP_PX = 16;
	private static final int VERTICAL_GAP_PX = 2;

	private static final class CompletionItem {
		final boolean snippet;
		final String keyword;
		final SnippetEntry snippetEntry;

		private CompletionItem(boolean snippet, String keyword, SnippetEntry snippetEntry) {
			this.snippet = snippet;
			this.keyword = keyword;
			this.snippetEntry = snippetEntry;
		}

		static CompletionItem ofKeyword(String keyword) {
			return new CompletionItem(false, keyword, null);
		}

		static CompletionItem ofSnippet(SnippetEntry entry) {
			return new CompletionItem(true, null, entry);
		}

		String getInsertionText() {
			if (snippet) {
				return snippetEntry != null ? snippetEntry.getContent() : "";
			}
			return keyword != null ? keyword : "";
		}

		String getDisplayText() {
			if (snippet && snippetEntry != null) {
				return "[Snippet] " + snippetEntry.getLabel() + " (" + snippetEntry.getCategory() + ")";
			}
			return keyword;
		}
	}

	private final JEditTextArea textArea;
	private final JPopupMenu popup = new JPopupMenu();
	private final DefaultListModel<CompletionItem> listModel = new DefaultListModel<>();
	private final JList<CompletionItem> candidateList = new JList<>(listModel);

	private final AWTEventListener awtKeyListener;
	private final FocusAdapter focusListener;
	private int prefixStartOffset = -1;

	public PovrayCompletionPopup(JEditTextArea textArea) {
		this.textArea = textArea;

		candidateList.setFocusable(false);
		candidateList.setVisibleRowCount(8);
		candidateList.setCellRenderer(new DefaultListCellRenderer() {
			@Override
			public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
					boolean cellHasFocus) {
				super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
				if (value instanceof CompletionItem) {
					setText(((CompletionItem) value).getDisplayText());
				}
				return this;
			}
		});

		popup.setFocusable(false);
		popup.add(new JScrollPane(candidateList));

		candidateList.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				if (e.getClickCount() == 2) {
					acceptSelection();
				}
			}
		});

		this.awtKeyListener = event -> {
			if (!(event instanceof KeyEvent)) {
				return;
			}
			KeyEvent e = (KeyEvent) event;
			if (!isEventFromTextArea(e.getComponent())) {
				return;
			}

			int id = e.getID();
			if (id == KeyEvent.KEY_PRESSED) {
				if (!popup.isVisible()) {
					return;
				}
				switch (e.getKeyCode()) {
				case KeyEvent.VK_DOWN:
					moveSelection(1);
					e.consume();
					break;

				case KeyEvent.VK_UP:
					moveSelection(-1);
					e.consume();
					break;

				case KeyEvent.VK_ENTER:
				case KeyEvent.VK_TAB:
					acceptSelection();
					e.consume();
					break;

				case KeyEvent.VK_ESCAPE:
					hidePopup();
					e.consume();
					break;

				default:
					break;
				}
			} else if (id == KeyEvent.KEY_TYPED) {
				char ch = e.getKeyChar();
				if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '#') {
					SwingUtilities.invokeLater(() -> refreshCompletion(false));
				} else if (popup.isVisible()) {
					hidePopup();
				}
			}
		};

		this.focusListener = new FocusAdapter() {
			@Override
			public void focusLost(FocusEvent e) {
				hidePopup();
			}
		};

		Toolkit.getDefaultToolkit()
			.addAWTEventListener(awtKeyListener, AWTEvent.KEY_EVENT_MASK);
		this.textArea.addFocusListener(focusListener);
	}

	private boolean isEventFromTextArea(Component src) {
		if (src == null || textArea == null) {
			return false;
		}
		return src == textArea || SwingUtilities.isDescendingFrom(src, textArea);
	}

	public void dispose() {
		hidePopup();
		Toolkit.getDefaultToolkit()
			.removeAWTEventListener(awtKeyListener);
		textArea.removeFocusListener(focusListener);
	}

	public void refreshCompletion(boolean forceManual) {
		if (!isPovBuffer(textArea.getBuffer())) {
			hidePopup();
			return;
		}

		int caret = textArea.getCaretPosition();
		int line = textArea.getCaretLine();
		int lineStart = textArea.getLineStartOffset(line);
		if (caret < lineStart) {
			hidePopup();
			return;
		}

		String lineBeforeCaret = textArea.getText(lineStart, caret - lineStart);
		if (lineBeforeCaret.contains("//")) {
			hidePopup();
			return;
		}

		int idx = lineBeforeCaret.length() - 1;
		while (idx >= 0) {
			char c = lineBeforeCaret.charAt(idx);
			if (Character.isLetterOrDigit(c) || c == '_' || c == '#')
				idx--;
			else
				break;
		}

		String prefix = lineBeforeCaret.substring(idx + 1);
		int minLen = forceManual ? 1 : MIN_AUTO_PREFIX_LENGTH;
		if (prefix.length() < minLen) {
			hidePopup();
			return;
		}

		List<String> keywordMatches = PovrayKeywords.findMatches(prefix, MAX_VISIBLE_MATCHES);
		int remainingForSnippets = Math.min(MAX_SNIPPET_MATCHES,
				Math.max(0, MAX_VISIBLE_MATCHES - keywordMatches.size()));
		List<SnippetEntry> snippetMatches = remainingForSnippets > 0
				? PovraySnippets.findMatches(prefix, remainingForSnippets)
				: List.of();

		List<CompletionItem> items = new ArrayList<>(keywordMatches.size() + snippetMatches.size());
		for (String kw : keywordMatches) {
			items.add(CompletionItem.ofKeyword(kw));
		}
		for (SnippetEntry snip : snippetMatches) {
			items.add(CompletionItem.ofSnippet(snip));
		}

		if (items.isEmpty()) {
			hidePopup();
			return;
		}

		prefixStartOffset = lineStart + idx + 1;
		listModel.clear();
		items.forEach(listModel::addElement);
		candidateList.setSelectedIndex(0);
		candidateList.ensureIndexIsVisible(0);

		showAtCaret(caret);
	}

	private void showAtCaret(int caret) {
		Point painterPt = textArea.offsetToXY(caret);
		if (painterPt == null) {
			return;
		}

		var painter = textArea.getPainter();
		var fm = painter.getFontMetrics();
		int lineHeight = fm.getHeight();
		int charWidth = Math.max(1, fm.charWidth('m'));
		int horizontalGap = charWidth + EXTRA_HORIZONTAL_GAP_PX;

		Point inTextArea = new Point(painterPt.x + horizontalGap, painterPt.y + lineHeight + VERTICAL_GAP_PX);
		SwingUtilities.convertPoint(painter, inTextArea, textArea);

		popup.pack();
		Dimension popupSize = popup.getPreferredSize();

		Point screenPos = new Point(inTextArea);
		SwingUtilities.convertPointToScreen(screenPos, textArea);
		Rectangle screenBounds = getUsableScreenBounds(screenPos);

		if (screenPos.x + popupSize.width > screenBounds.x + screenBounds.width) {
			screenPos.x = Math.max(screenBounds.x, screenBounds.x + screenBounds.width - popupSize.width);
		}
		if (screenPos.y + popupSize.height > screenBounds.y + screenBounds.height) {
			Point aboveInTextArea = new Point(painterPt.x + horizontalGap,
					painterPt.y - popupSize.height - VERTICAL_GAP_PX);
			SwingUtilities.convertPoint(painter, aboveInTextArea, textArea);
			Point aboveScreen = new Point(aboveInTextArea);
			SwingUtilities.convertPointToScreen(aboveScreen, textArea);
			screenPos.y = Math.max(screenBounds.y, aboveScreen.y);
		}

		Point clampedInTextArea = new Point(screenPos);
		SwingUtilities.convertPointFromScreen(clampedInTextArea, textArea);

		popup.show(textArea, clampedInTextArea.x, clampedInTextArea.y);
	}

	private Rectangle getUsableScreenBounds(Point pt) {
		GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
		GraphicsConfiguration targetGc = ge.getDefaultScreenDevice()
			.getDefaultConfiguration();

		for (var gd : ge.getScreenDevices()) {
			Rectangle b = gd.getDefaultConfiguration()
				.getBounds();
			if (b.contains(pt)) {
				targetGc = gd.getDefaultConfiguration();
				break;
			}
		}

		Rectangle bounds = targetGc.getBounds();
		Insets insets = Toolkit.getDefaultToolkit()
			.getScreenInsets(targetGc);
		return new Rectangle(bounds.x + insets.left, bounds.y + insets.top, bounds.width - insets.left - insets.right,
				bounds.height - insets.top - insets.bottom);
	}

	private void moveSelection(int delta) {
		int size = listModel.getSize();
		if (size == 0)
			return;

		int current = candidateList.getSelectedIndex();
		int next = Math.max(0, Math.min(size - 1, current + delta));
		candidateList.setSelectedIndex(next);
		candidateList.ensureIndexIsVisible(next);
	}

	private void acceptSelection() {
		CompletionItem selected = candidateList.getSelectedValue();
		if (selected != null && prefixStartOffset >= 0) {
			String insertion = selected.getInsertionText();
			int caret = textArea.getCaretPosition();
			JEditBuffer buffer = textArea.getBuffer();
			if (buffer != null && insertion != null && caret >= prefixStartOffset) {
				buffer.beginCompoundEdit();
				try {
					String normalized = insertion.replace("\r\n", "\n").replace('\r', '\n');
					buffer.remove(prefixStartOffset, caret - prefixStartOffset);
					buffer.insert(prefixStartOffset, normalized);
					textArea.moveCaretPosition(prefixStartOffset + normalized.length());
				} finally {
					buffer.endCompoundEdit();
				}
			}
		}
		hidePopup();
	}

	public void hidePopup() {
		prefixStartOffset = -1;
		if (popup.isVisible()) {
			popup.setVisible(false);
		}
	}

	private boolean isPovBuffer(JEditBuffer buffer) {
		if (buffer == null) {
			Log.log(Log.DEBUG, this, "isPovBuffer: buffer is null");
			return false;
		}

		String modeName = buffer.getMode() != null ? buffer.getMode()
			.getName() : buffer.getStringProperty("mode");

		String fileName = (buffer instanceof Buffer) ? ((Buffer) buffer).getName() : null;

		boolean match = "povray".equalsIgnoreCase(modeName) || "pov".equalsIgnoreCase(modeName)
				|| (fileName != null && (fileName.toLowerCase()
					.endsWith(".pov")
						|| fileName.toLowerCase()
							.endsWith(".inc")));

		Log.log(Log.DEBUG, this,
				"isPovBuffer: mode=" + modeName + ", file=" + fileName + ", bufferClass=" + buffer.getClass()
					.getName() + " -> " + match);

		return match;
	}
}