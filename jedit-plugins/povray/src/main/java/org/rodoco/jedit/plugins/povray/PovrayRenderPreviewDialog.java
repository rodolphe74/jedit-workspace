package org.rodoco.jedit.plugins.povray;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.BorderFactory;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

public class PovrayRenderPreviewDialog extends JDialog {

	private static final String ACTION_TOGGLE_FIT = "toggle-fit-to-window";
	private static final String ACTION_CLOSE = "close-preview";

	private final BufferedImage image;
	private final ImageCanvas canvas;
	private final JCheckBox fitToWindowCheck;

	public PovrayRenderPreviewDialog(Window owner, Path imagePath) throws IOException {
		super(owner, "Rendu POV-Ray — " + imagePath.getFileName(), ModalityType.MODELESS);
		this.image = ImageIO.read(imagePath.toFile());
		if (this.image == null) {
			throw new IOException("Impossible de lire l'image : " + imagePath);
		}

		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		setLayout(new BorderLayout(8, 8));

		this.canvas = new ImageCanvas(this.image);
		JScrollPane scrollPane = new JScrollPane(this.canvas);
		scrollPane.getViewport()
			.setBackground(new Color(30, 30, 30));
		add(scrollPane, BorderLayout.CENTER);

		JPanel bottomBar = new JPanel(new BorderLayout(8, 0));
		bottomBar.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));

		String info = String.format("%s  (%d × %d px)  —  [Espace] Ajuster   [Échap] Fermer",
				imagePath.toAbsolutePath(), image.getWidth(), image.getHeight());
		bottomBar.add(new JLabel(info), BorderLayout.WEST);

		JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
		this.fitToWindowCheck = new JCheckBox("Ajuster à la fenêtre", true);
		this.fitToWindowCheck.setFocusable(false);
		this.fitToWindowCheck.addActionListener(e -> setFitToWindow(fitToWindowCheck.isSelected()));
		controls.add(fitToWindowCheck);

		JButton closeButton = new JButton("Fermer");
		closeButton.setFocusable(false);
		closeButton.addActionListener(e -> dispose());
		controls.add(closeButton);

		bottomBar.add(controls, BorderLayout.EAST);
		add(bottomBar, BorderLayout.SOUTH);

		bindKeys();

		int initialW = Math.min(image.getWidth() + 40, 1280);
		int initialH = Math.min(image.getHeight() + 90, 860);
		setSize(Math.max(initialW, 480), Math.max(initialH, 320));
		setLocationRelativeTo(owner);
	}

	private void bindKeys() {
		InputMap canvasFocusedMap = canvas.getInputMap(JComponent.WHEN_FOCUSED);
		ActionMap canvasActionMap = canvas.getActionMap();
		KeyStroke spaceKey = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0);

		AbstractAction toggleFitAction = new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				setFitToWindow(!fitToWindowCheck.isSelected());
			}
		};

		canvasFocusedMap.put(spaceKey, ACTION_TOGGLE_FIT);
		canvasActionMap.put(ACTION_TOGGLE_FIT, toggleFitAction);

		JComponent root = getRootPane();
		InputMap rootWindowMap = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
		ActionMap rootActionMap = root.getActionMap();

		rootWindowMap.put(spaceKey, ACTION_TOGGLE_FIT);
		rootActionMap.put(ACTION_TOGGLE_FIT, toggleFitAction);

		KeyStroke escapeKey = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
		rootWindowMap.put(escapeKey, ACTION_CLOSE);
		rootActionMap.put(ACTION_CLOSE, new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				dispose();
			}
		});
	}

	private void setFitToWindow(boolean fitToWindow) {
		fitToWindowCheck.setSelected(fitToWindow);
		canvas.setFitToWindow(fitToWindow);
		canvas.revalidate();
		canvas.repaint();
	}

	public static void showPreview(Window owner, Path imagePath) {
		if (imagePath == null) {
			return;
		}
		try {
			PovrayRenderPreviewDialog dialog = new PovrayRenderPreviewDialog(owner, imagePath);
			dialog.setVisible(true);
			dialog.toFront();
			SwingUtilities.invokeLater(dialog.canvas::requestFocusInWindow);
		} catch (IOException ex) {
			org.gjt.sp.util.Log.log(org.gjt.sp.util.Log.ERROR, PovrayRenderPreviewDialog.class,
					"Erreur d'ouverture de l'aperçu PNG : " + imagePath, ex);
		}
	}

	private static final class ImageCanvas extends JComponent {
		private final BufferedImage img;
		private boolean fitToWindow = true;

		ImageCanvas(BufferedImage img) {
			this.img = img;
			setFocusable(true);
			setOpaque(true);
			setBackground(new Color(30, 30, 30));
		}

		void setFitToWindow(boolean fitToWindow) {
			this.fitToWindow = fitToWindow;
		}

		private Dimension computeTargetSize() {
			int imgW = img.getWidth();
			int imgH = img.getHeight();
			if (!fitToWindow) {
				return new Dimension(imgW, imgH);
			}

			int availW = getWidth();
			int availH = getHeight();
			Container parent = getParent();
			if (parent instanceof JViewport viewport) {
				Dimension extent = viewport.getExtentSize();
				if (extent.width > 0 && extent.height > 0) {
					availW = extent.width;
					availH = extent.height;
				}
			}

			if (availW <= 0 || availH <= 0) {
				return new Dimension(Math.min(imgW, 1024), Math.min(imgH, 720));
			}

			double scale = Math.min((double) availW / imgW, (double) availH / imgH);
			scale = Math.min(scale, 1.0);
			return new Dimension(Math.max(1, (int) Math.round(imgW * scale)),
					Math.max(1, (int) Math.round(imgH * scale)));
		}

		@Override
		public Dimension getPreferredSize() {
			return computeTargetSize();
		}

		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				g2.setColor(getBackground());
				g2.fillRect(0, 0, getWidth(), getHeight());

				Dimension target = computeTargetSize();
				int drawW = target.width;
				int drawH = target.height;
				int x = Math.max(0, (getWidth() - drawW) / 2);
				int y = Math.max(0, (getHeight() - drawH) / 2);

				g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
						fitToWindow ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
								: RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
				g2.drawImage(img, x, y, drawW, drawH, this);
			} finally {
				g2.dispose();
			}
		}
	}
}