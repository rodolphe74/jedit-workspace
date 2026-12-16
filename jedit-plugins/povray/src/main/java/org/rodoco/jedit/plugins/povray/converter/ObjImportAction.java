package org.rodoco.jedit.plugins.povray.converter;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;

public final class ObjImportAction {

	private ObjImportAction() {
	}

	public static void showDialog(View view) {
		if (view == null) {
			return;
		}
		JEditBuffer buffer = view.getBuffer();
		String sceneText = (buffer != null) ? buffer.getText(0, buffer.getLength()) : "";
		ObjImportDialog dialog = new ObjImportDialog(view, view, sceneText);
		dialog.setVisible(true);
	}
}