package org.rodoco.jedit.plugins.povray.completion;

import java.util.Map;
import java.util.WeakHashMap;

import org.gjt.sp.jedit.EditBus;
import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.jEdit;
import org.gjt.sp.jedit.textarea.JEditTextArea;
import org.rodoco.jedit.plugins.povray.BusListener;

public class PovrayCompletionManager {
	private final Map<JEditTextArea, PovrayCompletionPopup> popups = new WeakHashMap<>();
	private final BusListener busListener = new BusListener(this::installForAllViews, this::disposeAll);

	public void start() {
		EditBus.addToBus(busListener);
		installForAllViews();
	}

	public void stop() {
		EditBus.removeFromBus(busListener);
		disposeAll();
	}

	public void triggerCompletion(View view) {
		if (view == null || view.getTextArea() == null)
			return;

		PovrayCompletionPopup popup = installForTextArea(view.getTextArea());
		if (popup != null) {
			popup.refreshCompletion(true);
		}
	}

	private void installForAllViews() {
		for (View view : jEdit.getViews()) {
			installForView(view);
		}
	}

	private void installForView(View view) {
		if (view == null || view.getEditPanes() == null)
			return;

		for (var pane : view.getEditPanes()) {
			if (pane != null) {
				installForTextArea(pane.getTextArea());
			}
		}
	}

	private PovrayCompletionPopup installForTextArea(JEditTextArea textArea) {
		if (textArea == null)
			return null;

		return popups.computeIfAbsent(textArea, PovrayCompletionPopup::new);
	}

	private void disposeAll() {
		for (PovrayCompletionPopup popup : popups.values()) {
			if (popup != null) {
				popup.dispose();
			}
		}
		popups.clear();
	}
}