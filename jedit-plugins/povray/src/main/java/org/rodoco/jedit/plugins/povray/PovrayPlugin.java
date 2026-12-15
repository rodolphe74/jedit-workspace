package org.rodoco.jedit.plugins.povray;

import javax.swing.JMenuBar;
import javax.swing.SwingUtilities;

import org.gjt.sp.jedit.EditBus;
import org.gjt.sp.jedit.EditPlugin;
import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.jEdit;
import org.gjt.sp.jedit.msg.EditPaneUpdate;
import org.gjt.sp.jedit.msg.ViewUpdate;
import org.gjt.sp.util.Log;
import org.rodoco.jedit.plugins.povray.completion.PovrayCompletionManager;

public class PovrayPlugin extends EditPlugin {
	private static PovrayCompletionManager completionManager;
	private static MenuSyncListener menuSyncListener;

	@Override
	public void start() {
		Log.log(Log.MESSAGE, PovrayPlugin.class, "PovrayPlugin.start() begin");
		if (completionManager == null) {
			completionManager = new PovrayCompletionManager();
			Log.log(Log.DEBUG, PovrayPlugin.class, "Created PovrayCompletionManager");
		}
		completionManager.start();
		Log.log(Log.DEBUG, PovrayPlugin.class, "PovrayCompletionManager.start() called");

		if (menuSyncListener == null) {
			menuSyncListener = new MenuSyncListener();
			EditBus.addToBus(menuSyncListener);
			Log.log(Log.MESSAGE, PovrayPlugin.class, "Registered MenuSyncListener on EditBus");
		}
		attachToAllViewsLater("start()");
	}

	@Override
	public void stop() {
		Log.log(Log.MESSAGE, PovrayPlugin.class, "PovrayPlugin.stop() begin");
		if (menuSyncListener != null) {
			EditBus.removeFromBus(menuSyncListener);
			menuSyncListener = null;
			Log.log(Log.MESSAGE, PovrayPlugin.class, "Removed MenuSyncListener from EditBus");
		}
		detachFromAllViewsLater("stop()");

		if (completionManager != null) {
			completionManager.stop();
			Log.log(Log.DEBUG, PovrayPlugin.class, "PovrayCompletionManager.stop() called");
		}
	}

	public static void complete(View view) {
		Log.log(Log.DEBUG, PovrayPlugin.class, "PovrayPlugin.complete(view=" + describeView(view) + ")");
		if (completionManager == null) {
			completionManager = new PovrayCompletionManager();
			completionManager.start();
			Log.log(Log.WARNING, PovrayPlugin.class, "completionManager was null in complete(view), initialized");
		}
		completionManager.triggerCompletion(view);
	}

	private static void attachToAllViewsLater(String source) {
		SwingUtilities.invokeLater(() -> {
			View[] views = jEdit.getViews();
			int count = views != null ? views.length : 0;
			Log.log(Log.MESSAGE, PovrayPlugin.class,
					"attachToAllViewsLater [" + source + "] : viewsCount=" + count);
			if (views != null) {
				for (View v : views) {
					logAndAttach(v, source);
				}
			}
		});
	}

	private static void detachFromAllViewsLater(String source) {
		SwingUtilities.invokeLater(() -> {
			View[] views = jEdit.getViews();
			int count = views != null ? views.length : 0;
			Log.log(Log.MESSAGE, PovrayPlugin.class,
					"detachFromAllViewsLater [" + source + "] : viewsCount=" + count);
			if (views != null) {
				for (View v : views) {
					Log.log(Log.DEBUG, PovrayPlugin.class,
							"Detaching snippets menu [" + source + "] from " + describeView(v));
					PovraySnippetsMenuFactory.detachFromViewMenuBar(v);
				}
			}
		});
	}

	private static void logAndAttach(View view, String source) {
		if (view == null) {
			Log.log(Log.WARNING, PovrayPlugin.class,
					"logAndAttach [" + source + "] : view is null");
			return;
		}
		JMenuBar mb = view.getJMenuBar();
		Log.log(Log.MESSAGE, PovrayPlugin.class,
				"logAndAttach [" + source + "] : " + describeView(view)
						+ ", menuBar=" + (mb != null ? mb.getClass().getName() + " (menus=" + mb.getMenuCount() + ")" : "NULL"));
		PovraySnippetsMenuFactory.attachToViewMenuBar(view);
	}

	private static String describeView(View view) {
		if (view == null) {
			return "View[null]";
		}
		String title = view.getTitle();
		return "View@" + Integer.toHexString(System.identityHashCode(view))
				+ (title != null ? "(\"" + title + "\")" : "");
	}

	public static final class MenuSyncListener {
		@EditBus.EBHandler
		public void handleViewUpdate(ViewUpdate msg) {
			if (msg == null) {
				return;
			}
			Object what = msg.getWhat();
			View target = msg.getView() != null ? msg.getView() : jEdit.getActiveView();
			Log.log(Log.DEBUG, PovrayPlugin.class,
					"MenuSyncListener.handleViewUpdate : what=" + what + ", target=" + describeView(target));

			if (what == ViewUpdate.CREATED || what == ViewUpdate.EDIT_PANE_CHANGED) {
				SwingUtilities.invokeLater(() -> logAndAttach(target, "ViewUpdate:" + what));
			} else if (what == ViewUpdate.CLOSED) {
				SwingUtilities.invokeLater(() -> {
					Log.log(Log.DEBUG, PovrayPlugin.class,
							"MenuSyncListener.handleViewUpdate CLOSED : " + describeView(target));
					PovraySnippetsMenuFactory.detachFromViewMenuBar(target);
				});
			}
		}

		@EditBus.EBHandler
		public void handleEditPaneUpdate(EditPaneUpdate msg) {
			if (msg == null) {
				return;
			}
			Object what = msg.getWhat();
			if (what == EditPaneUpdate.CREATED && msg.getEditPane() != null) {
				View target = msg.getEditPane().getView() != null ? msg.getEditPane().getView() : jEdit.getActiveView();
				Log.log(Log.DEBUG, PovrayPlugin.class,
						"MenuSyncListener.handleEditPaneUpdate : what=" + what + ", target=" + describeView(target));
				SwingUtilities.invokeLater(() -> logAndAttach(target, "EditPaneUpdate:" + what));
			}
		}
	}
}