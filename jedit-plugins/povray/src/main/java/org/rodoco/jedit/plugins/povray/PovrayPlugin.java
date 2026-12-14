package org.rodoco.jedit.plugins.povray;

import org.gjt.sp.jedit.EditPlugin;
import org.gjt.sp.jedit.View;
import org.rodoco.jedit.plugins.povray.completion.PovrayCompletionManager;

public class PovrayPlugin extends EditPlugin {
	private static PovrayCompletionManager completionManager;

	@Override
	public void start() {
		if (completionManager == null) {
			completionManager = new PovrayCompletionManager();
		}
		completionManager.start();
	}

	@Override
	public void stop() {
		if (completionManager != null) {
			completionManager.stop();
		}
	}

	public static void complete(View view) {
		if (completionManager == null) {
			completionManager = new PovrayCompletionManager();
			completionManager.start();
		}
		completionManager.triggerCompletion(view);
	}
}