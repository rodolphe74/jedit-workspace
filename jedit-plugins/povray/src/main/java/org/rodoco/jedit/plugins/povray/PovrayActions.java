package org.rodoco.jedit.plugins.povray;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import org.gjt.sp.jedit.Buffer;
import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.gui.DockableWindowManager;
import org.gjt.sp.util.Log;

public final class PovrayActions {

	private static final String LOG_VIEWER_DOCKABLE = "log-viewer";
	private static final PovrayRenderService RENDER_SERVICE = new PovrayRenderService();

	private PovrayActions() {
	}

	public static void renderCurrentBuffer(View view) {
		if (view == null || view.getBuffer() == null) {
			return;
		}
		Buffer buffer = view.getBuffer();
		String pathStr = buffer.getPath();
		if (pathStr == null || pathStr.isBlank() || buffer.isNewFile()) {
			JOptionPane.showMessageDialog(view,
					"Enregistrez d'abord le fichier scène POV-Ray sur le disque avant de lancer le rendu.", "POV-Ray",
					JOptionPane.WARNING_MESSAGE);
			return;
		}

		if (buffer.isDirty()) {
			buffer.save(view, null, true);
		}

		Path sceneFile = Path.of(pathStr);
		if (!Files.isRegularFile(sceneFile)) {
			JOptionPane.showMessageDialog(view, "Fichier scène introuvable : " + sceneFile, "POV-Ray",
					JOptionPane.ERROR_MESSAGE);
			return;
		}

		DockableWindowManager dwm = view.getDockableWindowManager();
		if (dwm != null) {
			dwm.showDockableWindow(LOG_VIEWER_DOCKABLE);
		}

		Charset charset = resolveCharset(buffer.getStringProperty("encoding"));
		view.getStatus().setMessageAndClear("Rendu POV-Ray en cours : " + sceneFile.getFileName());

		RENDER_SERVICE.renderAsync(sceneFile, sceneFile.getParent(), charset, line -> {
			Log.log(Log.MESSAGE, PovrayActions.class, "[POV-Ray] " + line);
		}).whenComplete((result, throwable) -> SwingUtilities.invokeLater(() -> {
			if (throwable != null) {
				String message = throwable.getCause() != null ? throwable.getCause().getMessage()
						: throwable.getMessage();
				view.getStatus().setMessageAndClear("Erreur rendu POV-Ray");
				JOptionPane.showMessageDialog(view, "Erreur lors du lancement de POV-Ray :\n" + message, "POV-Ray",
						JOptionPane.ERROR_MESSAGE);
				return;
			}

			if (result.isSuccess()) {
				if (dwm != null) {
					dwm.hideDockableWindow(LOG_VIEWER_DOCKABLE);
				}
				String outInfo = result.outputImage() != null ? " → " + result.outputImage().getFileName() : "";
				view.getStatus().setMessageAndClear("Rendu POV-Ray terminé" + outInfo);
				if (result.outputImage() != null) {
					PovrayRenderPreviewDialog.showPreview(view, result.outputImage());
				}
			} else {
				view.getStatus().setMessageAndClear("POV-Ray terminé avec code " + result.exitCode());
				JOptionPane.showMessageDialog(view,
						"POV-Ray a retourné le code de sortie " + result.exitCode()
								+ ".\nConsultez le journal d'activité (Activity Log) pour le détail.",
						"POV-Ray", JOptionPane.WARNING_MESSAGE);
			}
		}));
	}

	public static void formatCurrentBuffer(View view) {
		PovrayCodeFormatter.formatCurrentBuffer(view);
	}

	private static Charset resolveCharset(String encodingName) {
		if (encodingName == null || encodingName.isBlank()) {
			return StandardCharsets.UTF_8;
		}
		try {
			return Charset.forName(encodingName);
		} catch (Exception ignored) {
			return StandardCharsets.UTF_8;
		}
	}
}