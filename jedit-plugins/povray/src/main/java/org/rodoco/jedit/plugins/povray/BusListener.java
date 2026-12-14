package org.rodoco.jedit.plugins.povray;

import org.gjt.sp.jedit.EditBus;
import org.gjt.sp.jedit.msg.EditPaneUpdate;
import org.gjt.sp.jedit.msg.ViewUpdate;

public class BusListener {
	private final Runnable onViewOrPaneChanged;
	private final Runnable onViewClosed;

	public BusListener(Runnable onViewOrPaneChanged, Runnable onViewClosed) {
		this.onViewOrPaneChanged = onViewOrPaneChanged;
		this.onViewClosed = onViewClosed;
	}

	@EditBus.EBHandler
	public void handleViewUpdate(ViewUpdate msg) {
		if (msg == null) {
			return;
		}
		if (msg.getWhat() == ViewUpdate.CREATED || msg.getWhat() == ViewUpdate.EDIT_PANE_CHANGED) {
			if (onViewOrPaneChanged != null) {
				onViewOrPaneChanged.run();
			}
		} else if (msg.getWhat() == ViewUpdate.CLOSED) {
			if (onViewClosed != null) {
				onViewClosed.run();
			}
		}
	}

	@EditBus.EBHandler
	public void handleEditPaneUpdate(EditPaneUpdate msg) {
		if (msg != null && msg.getWhat() == EditPaneUpdate.CREATED && onViewOrPaneChanged != null) {
			onViewOrPaneChanged.run();
		}
	}
}