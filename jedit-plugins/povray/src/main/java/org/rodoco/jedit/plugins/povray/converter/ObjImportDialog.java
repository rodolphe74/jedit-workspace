package org.rodoco.jedit.plugins.povray.converter;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.gjt.sp.jedit.textarea.JEditTextArea;
import org.rodoco.jedit.plugins.povray.converter.ObjToPovConverter.FaceTri;
import org.rodoco.jedit.plugins.povray.converter.ObjToPovConverter.MaterialDef;
import org.rodoco.jedit.plugins.povray.converter.ObjToPovConverter.MeshData;
import org.rodoco.jedit.plugins.povray.converter.PovrayCameraParser.CameraBasis;
import org.rodoco.jedit.plugins.povray.converter.PovrayCameraParser.CameraSpec;
import org.rodoco.jedit.plugins.povray.converter.PovrayCameraParser.CameraType;
import org.rodoco.jedit.plugins.povray.converter.PovrayCameraParser.Vec3;

public final class ObjImportDialog extends JDialog {

	private enum ViewMode {
		CAMERA("Caméra POV"), AXIS_X("Vue X (YZ) — G: objet+ancre | D: ancre seul"),
		AXIS_Y("Vue Y (XZ) — G: objet+ancre | D: ancre seul"), AXIS_Z("Vue Z (XY) — G: objet+ancre | D: ancre seul");

		final String title;

		ViewMode(String title) {
			this.title = title;
		}

		boolean isOrthoAxis() {
			return this == AXIS_X || this == AXIS_Y || this == AXIS_Z;
		}
	}

	private enum DragKind {
		NONE, MOVE_WITH_OBJECT, // Bouton gauche : déplace l'ancre ET l'objet
		REDEFINE_ANCHOR_ONLY // Bouton droit : déplace l'ancre sans bouger l'objet
	}

	private final View view;
	private final CameraSpec cameraSpec;

	private MeshData meshData;
	private double tx = 0.0;
	private double ty = 0.0;
	private double tz = 0.0;
	private double rx = 0.0;
	private double ry = 0.0;
	private double rz = 0.0;
	private double sx = 1.0;
	private double sy = 1.0;
	private double sz = 1.0;

	private double orthoSpan = 4.0;
	private Vec3 orthoCenter = new Vec3(0.0, 0.0, 0.0);
	private ViewMode focusedView = ViewMode.CAMERA;

	private boolean wireframeMode = false;
	private boolean showAnchorPoint = true;

	private final JTextField stepMoveField = new JTextField("0.5", 5);
	private final JTextField stepRotField = new JTextField("15.0", 5);
	private final JTextField stepScaleField = new JTextField("0.1", 5);

	private final JLabel statusLabel = new JLabel("Aucun fichier .obj chargé");
	private final ViewportPanel cameraViewport = new ViewportPanel(ViewMode.CAMERA);
	private final ViewportPanel xViewport = new ViewportPanel(ViewMode.AXIS_X);
	private final ViewportPanel yViewport = new ViewportPanel(ViewMode.AXIS_Y);
	private final ViewportPanel zViewport = new ViewportPanel(ViewMode.AXIS_Z);

	public ObjImportDialog(Frame owner, View view, String currentSceneText) {
		super(owner, "Importer un objet Wavefront (.obj) dans POV-Ray", true);
		this.view = view;
		this.cameraSpec = PovrayCameraParser.parseCameraFromScene(currentSceneText);

		initUi();
		pack();
		setLocationRelativeTo(owner);
	}

	private void initUi() {
		setLayout(new BorderLayout(8, 8));

		// Barre supérieure : chargement OBJ, modes d'affichage, zoom axes, infos caméra
		JPanel topPanel = new JPanel(new BorderLayout(6, 4));
		topPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));

		JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		JButton openBtn = new JButton("Choisir un .obj...");
		openBtn.addActionListener(e -> chooseObjFile());
		fileRow.add(openBtn);
		fileRow.add(statusLabel);

		JToggleButton wireBtn = new JToggleButton("Fil de fer");
		wireBtn.addActionListener(e -> {
			wireframeMode = wireBtn.isSelected();
			refreshAllViewports();
		});
		fileRow.add(wireBtn);

		JCheckBox anchorBox = new JCheckBox("Point d'ancrage", showAnchorPoint);
		anchorBox.addActionListener(e -> {
			showAnchorPoint = anchorBox.isSelected();
			refreshAllViewports();
		});
		fileRow.add(anchorBox);

		JButton centerAnchorBtn = new JButton("Centrer sur l'ancre");
		centerAnchorBtn.addActionListener(e -> {
			orthoCenter = new Vec3(tx, ty, tz);
			refreshAllViewports();
		});
		fileRow.add(centerAnchorBtn);

		JButton zoomOrthoInBtn = new JButton("Zoom + axes");
		zoomOrthoInBtn.addActionListener(e -> {
			orthoSpan = Math.max(0.5, orthoSpan * 0.8);
			refreshAllViewports();
		});
		fileRow.add(zoomOrthoInBtn);

		JButton zoomOrthoOutBtn = new JButton("Zoom - axes");
		zoomOrthoOutBtn.addActionListener(e -> {
			orthoSpan = Math.min(200.0, orthoSpan * 1.25);
			refreshAllViewports();
		});
		fileRow.add(zoomOrthoOutBtn);

		JLabel camLabel = new JLabel("Caméra : " + cameraSpec.type + " @ <" + fmt(cameraSpec.location.x) + ", "
				+ fmt(cameraSpec.location.y) + ", " + fmt(cameraSpec.location.z) + ">");
		topPanel.add(fileRow, BorderLayout.WEST);
		topPanel.add(camLabel, BorderLayout.EAST);
		add(topPanel, BorderLayout.NORTH);

		// Grille 2x2 : Caméra, Vue X, Vue Y, Vue Z
		JPanel grid4 = new JPanel(new GridLayout(2, 2, 6, 6));
		grid4.setPreferredSize(new Dimension(880, 560));
		grid4.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 4));
		grid4.add(cameraViewport);
		grid4.add(xViewport);
		grid4.add(yViewport);
		grid4.add(zViewport);
		add(grid4, BorderLayout.CENTER);

		// Panneau latéral droit : cadrage auto + Translate / Rotate / Scale
		// indépendants
		JPanel controls = new JPanel(new GridLayout(0, 1, 6, 6));
		controls.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 8));

		JButton autoFrameBtn = new JButton("Cadrage auto (T / S)");
		autoFrameBtn.setToolTipText("Ajuste scale et translate pour cadrer l'objet devant la caméra");
		autoFrameBtn.addActionListener(e -> autoFrameMesh());
		controls.add(autoFrameBtn);

		JPanel stepPanel = new JPanel(new GridLayout(3, 2, 4, 2));
		stepPanel.setBorder(BorderFactory.createTitledBorder("Pas d'incrément"));
		stepPanel.add(new JLabel("Pas Trans :"));
		stepPanel.add(stepMoveField);
		stepPanel.add(new JLabel("Pas Rot (°) :"));
		stepPanel.add(stepRotField);
		stepPanel.add(new JLabel("Pas Scale :"));
		stepPanel.add(stepScaleField);
		controls.add(stepPanel);

		controls.add(buildAxisGroup("Translate", () -> {
			double d = getStep(stepMoveField, 0.5);
			tx -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepMoveField, 0.5);
			tx += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepMoveField, 0.5);
			ty -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepMoveField, 0.5);
			ty += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepMoveField, 0.5);
			tz -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepMoveField, 0.5);
			tz += d;
			refreshAllViewports();
		}));

		controls.add(buildAxisGroup("Rotate", () -> {
			double d = getStep(stepRotField, 15.0);
			rx -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepRotField, 15.0);
			rx += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepRotField, 15.0);
			ry -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepRotField, 15.0);
			ry += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepRotField, 15.0);
			rz -= d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepRotField, 15.0);
			rz += d;
			refreshAllViewports();
		}));

		controls.add(buildAxisGroup("Scale", () -> {
			double d = getStep(stepScaleField, 0.1);
			sx = Math.max(0.01, sx - d);
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepScaleField, 0.1);
			sx += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepScaleField, 0.1);
			sy = Math.max(0.01, sy - d);
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepScaleField, 0.1);
			sy += d;
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepScaleField, 0.1);
			sz = Math.max(0.01, sz - d);
			refreshAllViewports();
		}, () -> {
			double d = getStep(stepScaleField, 0.1);
			sz += d;
			refreshAllViewports();
		}));

		JButton resetBtn = new JButton("Réinitialiser transfo");
		resetBtn.addActionListener(e -> {
			tx = 0.0;
			ty = 0.0;
			tz = 0.0;
			rx = 0.0;
			ry = 0.0;
			rz = 0.0;
			sx = 1.0;
			sy = 1.0;
			sz = 1.0;
			orthoCenter = new Vec3(0.0, 0.0, 0.0);
			refreshAllViewports();
		});
		controls.add(resetBtn);

		add(controls, BorderLayout.EAST);

		// Barre inférieure : insertion dans jEdit / annulation
		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
		JButton insertBtn = new JButton("Insérer (#declare + object)");
		insertBtn.addActionListener(e -> insertIntoBuffer());
		JButton cancelBtn = new JButton("Annuler");
		cancelBtn.addActionListener(e -> dispose());
		bottom.add(insertBtn);
		bottom.add(cancelBtn);
		add(bottom, BorderLayout.SOUTH);
	}

	private JPanel buildAxisGroup(String title, Runnable xMinus, Runnable xPlus, Runnable yMinus, Runnable yPlus,
			Runnable zMinus, Runnable zPlus) {
		JPanel p = new JPanel(new GridLayout(3, 3, 3, 3));
		p.setBorder(BorderFactory.createTitledBorder(title));

		p.add(new JLabel("X"));
		p.add(btn("-", xMinus));
		p.add(btn("+", xPlus));

		p.add(new JLabel("Y"));
		p.add(btn("-", yMinus));
		p.add(btn("+", yPlus));

		p.add(new JLabel("Z"));
		p.add(btn("-", zMinus));
		p.add(btn("+", zPlus));
		return p;
	}

	private JButton btn(String label, Runnable action) {
		JButton b = new JButton(label);
		b.addActionListener(e -> action.run());
		return b;
	}

	private void chooseObjFile() {
		JFileChooser chooser = new JFileChooser();
		chooser.setFileFilter(new FileNameExtensionFilter("Wavefront OBJ (*.obj)", "obj"));
		if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
			File file = chooser.getSelectedFile();
			try {
				this.meshData = ObjToPovConverter.parseObjFile(file);
				statusLabel.setText(meshData.objectIdentifier + " (" + meshData.triangles.size() + " tris)");
				rx = 0.0;
				ry = 0.0;
				rz = 0.0;
				autoFrameMesh();
			} catch (IOException ex) {
				JOptionPane.showMessageDialog(this, "Erreur de lecture OBJ : " + ex.getMessage(), "Erreur",
						JOptionPane.ERROR_MESSAGE);
			}
		}
	}

	private void autoFrameMesh() {
		if (meshData == null || meshData.vertices.isEmpty()) {
			return;
		}

		double minX = Double.POSITIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY;
		double maxY = Double.NEGATIVE_INFINITY;
		double maxZ = Double.NEGATIVE_INFINITY;
		for (Vec3 v : meshData.vertices) {
			if (v.x < minX)
				minX = v.x;
			if (v.y < minY)
				minY = v.y;
			if (v.z < minZ)
				minZ = v.z;
			if (v.x > maxX)
				maxX = v.x;
			if (v.y > maxY)
				maxY = v.y;
			if (v.z > maxZ)
				maxZ = v.z;
		}

		double dx = Math.max(1e-4, maxX - minX);
		double dy = Math.max(1e-4, maxY - minY);
		double dz = Math.max(1e-4, maxZ - minZ);
		double maxSpan = Math.max(dx, Math.max(dy, dz));

		double targetSize = 2.0;
		double uniformScale = targetSize / maxSpan;
		sx = uniformScale;
		sy = uniformScale;
		sz = uniformScale;

		int w = Math.max(1, cameraViewport.getWidth());
		int h = Math.max(1, cameraViewport.getHeight());
		CameraBasis basis = cameraSpec.computeBasis((double) w / (double) h);

		double dist;
		if (cameraSpec.hasLookAt) {
			dist = Math.max(1.5, cameraSpec.lookAt.sub(basis.eye)
				.length());
		} else {
			dist = Math.max(3.0, targetSize * 2.2);
		}

		Vec3 targetCenter = basis.eye.add(basis.forwardAxis.scale(dist));
		Vec3 localCenter = new Vec3((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
		Vec3 scaledCenter = new Vec3(localCenter.x * sx, localCenter.y * sy, localCenter.z * sz);

		tx = targetCenter.x - scaledCenter.x;
		ty = targetCenter.y - scaledCenter.y;
		tz = targetCenter.z - scaledCenter.z;

		orthoCenter = new Vec3(tx, ty, tz);
		orthoSpan = Math.max(3.0, targetSize * 2.0);
		refreshAllViewports();
	}

	private void refreshAllViewports() {
		cameraViewport.repaint();
		xViewport.repaint();
		yViewport.repaint();
		zViewport.repaint();
	}

	private void insertIntoBuffer() {
		if (meshData == null || view == null) {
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

		String snippet = ObjToPovConverter.generatePovraySnippet(meshData, new Vec3(tx, ty, tz), new Vec3(rx, ry, rz),
				new Vec3(sx, sy, sz));

		int caret = textArea.getCaretPosition();
		buffer.beginCompoundEdit();
		try {
			buffer.insert(caret, snippet);
		} finally {
			buffer.endCompoundEdit();
		}
		dispose();
	}

	/**
	 * Applique un déplacement du point d'ancrage dAnchor = <dtx, dty, dtz> : -
	 * moveWithObject == true : déplace l'ancre ET l'objet en monde (tx/ty/tz
	 * changent, sommets locaux inchangés). - moveWithObject == false : déplace
	 * l'ancre seule sans bouger l'objet en monde (on compense sur les sommets
	 * locaux via (R * S)^-1 * (-dAnchor)).
	 */
	private void applyAnchorDelta(double dtx, double dty, double dtz, boolean moveWithObject) {
		if (Math.abs(dtx) < 1e-12 && Math.abs(dty) < 1e-12 && Math.abs(dtz) < 1e-12) {
			return;
		}
		tx += dtx;
		ty += dty;
		tz += dtz;

		if (!moveWithObject && meshData != null && !meshData.vertices.isEmpty()) {
			Vec3 invDeltaWorld = new Vec3(-dtx, -dty, -dtz);
			Vec3 unrotated = rotateInverseDeg(invDeltaWorld, rx, ry, rz);
			double invSx = (Math.abs(sx) > 1e-9) ? (1.0 / sx) : 1.0;
			double invSy = (Math.abs(sy) > 1e-9) ? (1.0 / sy) : 1.0;
			double invSz = (Math.abs(sz) > 1e-9) ? (1.0 / sz) : 1.0;
			Vec3 localDelta = new Vec3(unrotated.x * invSx, unrotated.y * invSy, unrotated.z * invSz);

			for (int i = 0; i < meshData.vertices.size(); i++) {
				Vec3 v = meshData.vertices.get(i);
				meshData.vertices.set(i, new Vec3(v.x + localDelta.x, v.y + localDelta.y, v.z + localDelta.z));
			}
		}
	}

	private Vec3 transformPoint(Vec3 v) {
		double x = v.x * sx;
		double y = v.y * sy;
		double z = v.z * sz;
		Vec3 rotated = rotateForwardDeg(new Vec3(x, y, z), rx, ry, rz);
		return new Vec3(rotated.x + tx, rotated.y + ty, rotated.z + tz);
	}

	private static Vec3 rotateForwardDeg(Vec3 v, double degX, double degY, double degZ) {
		double radX = Math.toRadians(degX);
		double radY = Math.toRadians(degY);
		double radZ = Math.toRadians(degZ);

		// Rotation X
		double cx = Math.cos(radX);
		double sxSin = Math.sin(radX);
		double y1 = v.y * cx - v.z * sxSin;
		double z1 = v.y * sxSin + v.z * cx;
		double x1 = v.x;

		// Rotation Y
		double cy = Math.cos(radY);
		double sySin = Math.sin(radY);
		double x2 = x1 * cy + z1 * sySin;
		double z2 = -x1 * sySin + z1 * cy;
		double y2 = y1;

		// Rotation Z
		double cz = Math.cos(radZ);
		double szSin = Math.sin(radZ);
		double x3 = x2 * cz - y2 * szSin;
		double y3 = x2 * szSin + y2 * cz;

		return new Vec3(x3, y3, z2);
	}

	/**
	 * Inverse de rotateForwardDeg (ordre Rz * Ry * Rx -> Rx^T * Ry^T * Rz^T).
	 */
	private static Vec3 rotateInverseDeg(Vec3 v, double degX, double degY, double degZ) {
		double radX = Math.toRadians(degX);
		double radY = Math.toRadians(degY);
		double radZ = Math.toRadians(degZ);

		// Rz^T
		double cz = Math.cos(radZ);
		double szSin = Math.sin(radZ);
		double x1 = v.x * cz + v.y * szSin;
		double y1 = -v.x * szSin + v.y * cz;
		double z1 = v.z;

		// Ry^T
		double cy = Math.cos(radY);
		double sySin = Math.sin(radY);
		double x2 = x1 * cy - z1 * sySin;
		double z2 = x1 * sySin + z1 * cy;
		double y2 = y1;

		// Rx^T
		double cx = Math.cos(radX);
		double sxSin = Math.sin(radX);
		double y3 = y2 * cx + z2 * sxSin;
		double z3 = -y2 * sxSin + z2 * cx;
		double x3 = x2;

		return new Vec3(x3, y3, z3);
	}

	private static double getStep(JTextField field, double fallback) {
		try {
			return Double.parseDouble(field.getText()
				.trim());
		} catch (Exception ex) {
			return fallback;
		}
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}

	private final class ViewportPanel extends JPanel {
		private final ViewMode mode;
		private BufferedImage frame;
		private double[] zBuffer;

		private DragKind activeDrag = DragKind.NONE;
		private int lastMouseX = 0;
		private int lastMouseY = 0;

		ViewportPanel(ViewMode mode) {
			this.mode = mode;
			setBorder(BorderFactory.createLineBorder(Color.DARK_GRAY, 1));

			addMouseListener(new MouseAdapter() {
				@Override
				public void mousePressed(MouseEvent e) {
					focusedView = mode;
					if (mode.isOrthoAxis()) {
						if (SwingUtilities.isLeftMouseButton(e)) {
							activeDrag = DragKind.MOVE_WITH_OBJECT;
							lastMouseX = e.getX();
							lastMouseY = e.getY();
							setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
						} else if (SwingUtilities.isRightMouseButton(e)) {
							activeDrag = DragKind.REDEFINE_ANCHOR_ONLY;
							lastMouseX = e.getX();
							lastMouseY = e.getY();
							setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
						}
					}
					refreshAllViewports();
				}

				@Override
				public void mouseReleased(MouseEvent e) {
					if (activeDrag != DragKind.NONE) {
						activeDrag = DragKind.NONE;
						setCursor(Cursor.getDefaultCursor());
						refreshAllViewports();
					}
				}
			});

			addMouseMotionListener(new MouseMotionAdapter() {
				@Override
				public void mouseDragged(MouseEvent e) {
					if (activeDrag == DragKind.NONE || !mode.isOrthoAxis()) {
						return;
					}
					int dxPx = e.getX() - lastMouseX;
					int dyPx = e.getY() - lastMouseY;
					lastMouseX = e.getX();
					lastMouseY = e.getY();

					boolean moveWithObject = (activeDrag == DragKind.MOVE_WITH_OBJECT);
					applyScreenDeltaToAnchor(dxPx, dyPx, moveWithObject);
					refreshAllViewports();
				}
			});
		}

		private void applyScreenDeltaToAnchor(int dxPx, int dyPx, boolean moveWithObject) {
			int w = Math.max(1, getWidth());
			int h = Math.max(1, getHeight());
			double aspect = (double) w / (double) h;
			double halfH = orthoSpan * 0.5;
			double halfW = halfH * aspect;

			double du = (dxPx / (double) w) * (2.0 * halfW);
			double dv = -(dyPx / (double) h) * (2.0 * halfH);

			double dtx = 0.0;
			double dty = 0.0;
			double dtz = 0.0;

			if (mode == ViewMode.AXIS_X) {
				// horizontal = Z, vertical = Y
				dtz = du;
				dty = dv;
			} else if (mode == ViewMode.AXIS_Y) {
				// horizontal = X, vertical = Z
				dtx = du;
				dtz = dv;
			} else if (mode == ViewMode.AXIS_Z) {
				// horizontal = X, vertical = Y
				dtx = du;
				dty = dv;
			}

			applyAnchorDelta(dtx, dty, dtz, moveWithObject);
		}

		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			int w = Math.max(1, getWidth());
			int h = Math.max(1, getHeight());

			if (frame == null || frame.getWidth() != w || frame.getHeight() != h) {
				frame = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
				zBuffer = new double[w * h];
			}

			Arrays.fill(zBuffer, Double.POSITIVE_INFINITY);
			Graphics2D ig = frame.createGraphics();
			ig.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			ig.setColor(new Color(28, 30, 36));
			ig.fillRect(0, 0, w, h);

			CameraBasis basis = (mode == ViewMode.CAMERA) ? cameraSpec.computeBasis((double) w / (double) h) : null;

			drawAxisGrid(ig, basis, w, h);

			if (meshData != null && !meshData.triangles.isEmpty()) {
				Vec3 lightDir = (basis != null) ? basis.forwardAxis.scale(-1.0)
					.add(basis.upAxis.scale(0.6))
					.add(basis.rightAxis.scale(0.4))
					.normalize() : getOrthoLightDir();

				for (FaceTri tri : meshData.triangles) {
					Vec3 p0 = transformPoint(meshData.vertices.get(tri.v0));
					Vec3 p1 = transformPoint(meshData.vertices.get(tri.v1));
					Vec3 p2 = transformPoint(meshData.vertices.get(tri.v2));

					double[] s0 = projectToScreen(p0, basis, w, h);
					double[] s1 = projectToScreen(p1, basis, w, h);
					double[] s2 = projectToScreen(p2, basis, w, h);
					if (s0 == null || s1 == null || s2 == null) {
						continue;
					}

					if (wireframeMode) {
						ig.setColor(new Color(145, 205, 255));
						int x0 = (int) Math.round(s0[0]);
						int y0 = (int) Math.round(s0[1]);
						int x1 = (int) Math.round(s1[0]);
						int y1 = (int) Math.round(s1[1]);
						int x2 = (int) Math.round(s2[0]);
						int y2 = (int) Math.round(s2[1]);
						ig.drawLine(x0, y0, x1, y1);
						ig.drawLine(x1, y1, x2, y2);
						ig.drawLine(x2, y2, x0, y0);
					} else {
						Vec3 e1 = p1.sub(p0);
						Vec3 e2 = p2.sub(p0);
						Vec3 faceNormal = e1.cross(e2)
							.normalize();

						double ndotl = Math.max(0.0, faceNormal.dot(lightDir));
						double shade = 0.25 + 0.75 * ndotl;

						MaterialDef mat = meshData.materials
							.get(Math.min(tri.materialIndex, meshData.materials.size() - 1));
						int cr = clampByte((int) Math.round(mat.r * 255.0 * shade));
						int cg = clampByte((int) Math.round(mat.g * 255.0 * shade));
						int cb = clampByte((int) Math.round(mat.b * 255.0 * shade));
						int rgb = (0xFF << 24) | (cr << 16) | (cg << 8) | cb;

						rasterizeTriangle(s0, s1, s2, rgb, w, h);
					}
				}
			}

			drawAnchorMarker(ig, basis, w, h);

			ig.setColor(focusedView == mode ? new Color(255, 205, 70) : Color.WHITE);
			ig.drawString(mode.title, 10, 18);

			if (focusedView == mode) {
				ig.setStroke(new BasicStroke(2.0f));
				ig.drawRect(1, 1, w - 3, h - 3);
			}

			ig.dispose();
			g.drawImage(frame, 0, 0, null);
		}

		private Vec3 getOrthoLightDir() {
			switch (mode) {
			case AXIS_X:
				return new Vec3(0.85, 0.45, 0.25).normalize();
			case AXIS_Y:
				return new Vec3(0.25, 0.85, -0.45).normalize();
			case AXIS_Z:
			default:
				return new Vec3(0.35, 0.50, -0.78).normalize();
			}
		}

		private void drawAxisGrid(Graphics2D ig, CameraBasis basis, int w, int h) {
			double[] originScreen = projectToScreen(new Vec3(0.0, 0.0, 0.0), basis, w, h);
			if (originScreen == null) {
				return;
			}
			int ox = (int) Math.round(originScreen[0]);
			int oy = (int) Math.round(originScreen[1]);

			ig.setColor(new Color(55, 60, 72));
			ig.drawLine(0, oy, w, oy);
			ig.drawLine(ox, 0, ox, h);
		}

		private void drawAnchorMarker(Graphics2D ig, CameraBasis basis, int w, int h) {
			if (!showAnchorPoint) {
				return;
			}
			Vec3 anchorWorld = new Vec3(tx, ty, tz);
			double[] proj = projectToScreen(anchorWorld, basis, w, h);
			if (proj == null) {
				return;
			}
			int ax = (int) Math.round(proj[0]);
			int ay = (int) Math.round(proj[1]);
			if (ax < -20 || ax > w + 20 || ay < -20 || ay > h + 20) {
				return;
			}

			ig.setColor(Color.WHITE);
			ig.fillOval(ax - 7, ay - 7, 14, 14);
			ig.setColor(new Color(235, 30, 30));
			ig.fillOval(ax - 5, ay - 5, 10, 10);
			ig.drawLine(ax - 11, ay, ax + 11, ay);
			ig.drawLine(ax, ay - 11, ax, ay + 11);
		}

		private double[] projectToScreen(Vec3 worldPt, CameraBasis basis, int w, int h) {
			if (mode == ViewMode.CAMERA && basis != null) {
				Vec3 rel = worldPt.sub(basis.eye);
				double rxCam = rel.dot(basis.rightAxis);
				double uyCam = rel.dot(basis.upAxis);
				double fzCam = rel.dot(basis.forwardAxis);

				if (fzCam <= 0.05) {
					return null;
				}

				double ndcX;
				double ndcY;
				if (basis.spec.type == CameraType.ORTHOGRAPHIC) {
					ndcX = (2.0 * rxCam) / Math.max(1e-4, basis.rightWidth);
					ndcY = (2.0 * uyCam) / Math.max(1e-4, basis.upHeight);
				} else {
					double scaleFactor = basis.focalLength / fzCam;
					ndcX = (2.0 * rxCam * scaleFactor) / Math.max(1e-4, basis.rightWidth);
					ndcY = (2.0 * uyCam * scaleFactor) / Math.max(1e-4, basis.upHeight);
				}

				double px = (ndcX * 0.5 + 0.5) * w;
				double py = (-ndcY * 0.5 + 0.5) * h;
				return new double[] { px, py, fzCam };
			}

			double aspect = (double) w / (double) h;
			double halfH = orthoSpan * 0.5;
			double halfW = halfH * aspect;

			double u;
			double v;
			double depth;
			if (mode == ViewMode.AXIS_X) {
				u = worldPt.z - orthoCenter.z;
				v = worldPt.y - orthoCenter.y;
				depth = -(worldPt.x - orthoCenter.x) + 1000.0;
			} else if (mode == ViewMode.AXIS_Y) {
				u = worldPt.x - orthoCenter.x;
				v = worldPt.z - orthoCenter.z;
				depth = -(worldPt.y - orthoCenter.y) + 1000.0;
			} else {
				u = worldPt.x - orthoCenter.x;
				v = worldPt.y - orthoCenter.y;
				depth = (worldPt.z - orthoCenter.z) + 1000.0;
			}

			double px = (u / Math.max(1e-4, halfW) * 0.5 + 0.5) * w;
			double py = (-v / Math.max(1e-4, halfH) * 0.5 + 0.5) * h;
			return new double[] { px, py, depth };
		}

		private void rasterizeTriangle(double[] a, double[] b, double[] c, int rgb, int w, int h) {
			int minX = Math.max(0, (int) Math.floor(Math.min(a[0], Math.min(b[0], c[0]))));
			int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))));
			int minY = Math.max(0, (int) Math.floor(Math.min(a[1], Math.min(b[1], c[1]))));
			int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))));

			double area = edge(a[0], a[1], b[0], b[1], c[0], c[1]);
			if (Math.abs(area) < 1e-6) {
				return;
			}

			for (int y = minY; y <= maxY; y++) {
				for (int x = minX; x <= maxX; x++) {
					double px = x + 0.5;
					double py = y + 0.5;
					double w0 = edge(b[0], b[1], c[0], c[1], px, py) / area;
					double w1 = edge(c[0], c[1], a[0], a[1], px, py) / area;
					double w2 = 1.0 - w0 - w1;
					if (w0 >= 0.0 && w1 >= 0.0 && w2 >= 0.0) {
						double depth = w0 * a[2] + w1 * b[2] + w2 * c[2];
						int idx = y * w + x;
						if (depth < zBuffer[idx]) {
							zBuffer[idx] = depth;
							frame.setRGB(x, y, rgb);
						}
					}
				}
			}
		}

		private double edge(double ax, double ay, double bx, double by, double px, double py) {
			return (px - ax) * (by - ay) - (py - ay) * (bx - ax);
		}

		private int clampByte(int v) {
			return Math.max(0, Math.min(255, v));
		}
	}
}