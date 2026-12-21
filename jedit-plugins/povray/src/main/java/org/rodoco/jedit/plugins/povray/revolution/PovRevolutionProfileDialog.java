package org.rodoco.jedit.plugins.povray.revolution;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;

public final class PovRevolutionProfileDialog extends JDialog {

	private static final long serialVersionUID = 5192837465019283741L;

	private enum ShapeKind {
		LATHE("lathe"), SOR("sor");

		final String keyword;

		ShapeKind(String keyword) {
			this.keyword = keyword;
		}
	}

	private enum PointRole {
		ON_CURVE, GUIDE_ONLY, BEZIER_HANDLE, INVALID_SOR
	}

	private final View view;

	private final JComboBox<ShapeKind> shapeCombo = new JComboBox<>(ShapeKind.values());
	private final JComboBox<String> splineCombo = new JComboBox<>(
			new String[] { "linear_spline", "quadratic_spline", "cubic_spline", "bezier_spline" });
	private final JTextField nameField = new JTextField("Obj_Revolution", 14);
	private final JCheckBox declareCheck = new JCheckBox("#declare", true);
	private final JCheckBox mirrorPreviewCheck = new JCheckBox("Miroir axe Y", true);
	private final JSpinner gridStepSpinner = new JSpinner(new SpinnerNumberModel(0.5, 0.1, 5.0, 0.5));
	private final JSpinner maxRadiusSpinner = new JSpinner(new SpinnerNumberModel(5.0, 1.0, 20.0, 1.0));
	private final JSpinner maxHeightSpinner = new JSpinner(new SpinnerNumberModel(6.0, 1.0, 20.0, 1.0));

	private final JLabel statusLabel = new JLabel(" ");
	private final ProfileGridPanel gridPanel = new ProfileGridPanel();
	private final JTextArea codeArea = new JTextArea(12, 42);

	private final List<Point2D.Double> points = new ArrayList<>();

	public static void showDialog(View view) {
		Window win = (view != null) ? SwingUtilities.getWindowAncestor(view) : null;
		java.awt.Frame owner = (win instanceof java.awt.Frame) ? (java.awt.Frame) win : null;
		PovRevolutionProfileDialog dlg = new PovRevolutionProfileDialog(owner, view);
		dlg.setVisible(true);
	}

	private PovRevolutionProfileDialog(java.awt.Frame owner, View view) {
		super(owner, "Editeur graphique de profil (lathe / sor)", true);
		this.view = view;

		seedDefaultPoints();
		buildUi();
		wireEvents();
		syncSplineAvailability();
		rebuildCode();

		setSize(1280, 700);
		setLocationRelativeTo(owner);
	}

	private void seedDefaultPoints() {
		points.clear();
		// 8 points = 2 segments Bezier valides (et compatible cubic_spline /
		// linear_spline)
		points.add(new Point2D.Double(0.2, 0.0));
		points.add(new Point2D.Double(1.8, 0.3));
		points.add(new Point2D.Double(0.8, 1.6));
		points.add(new Point2D.Double(2.3, 2.8));
		points.add(new Point2D.Double(2.3, 2.8));
		points.add(new Point2D.Double(1.2, 4.1));
		points.add(new Point2D.Double(2.1, 4.9));
		points.add(new Point2D.Double(1.7, 5.5));
	}

	private void buildUi() {
		setLayout(new BorderLayout(8, 8));
		((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		top.add(new JLabel("Objet :"));
		top.add(shapeCombo);
		top.add(new JLabel("Spline :"));
		top.add(splineCombo);
		top.add(declareCheck);
		top.add(nameField);
		top.add(mirrorPreviewCheck);
		add(top, BorderLayout.NORTH);

		JPanel gridBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
		gridBar.add(new JLabel("Pas :"));
		gridBar.add(gridStepSpinner);
		gridBar.add(new JLabel("R max :"));
		gridBar.add(maxRadiusSpinner);
		gridBar.add(new JLabel("Y max :"));
		gridBar.add(maxHeightSpinner);

		JButton pad4Btn = new JButton("Completer 4k");
		pad4Btn.setToolTipText("Duplique le dernier point jusqu'au prochain multiple de 4 (bezier_spline)");
		pad4Btn.addActionListener(e -> padBezierToMultipleOf4());

		JButton alignC1Btn = new JButton("Align. C1");
		alignC1Btn.setToolTipText("Aligne les poignees autour des jonctions de segments Bezier");
		alignC1Btn.addActionListener(e -> alignBezierJunctionsC1());

		JButton clearBtn = new JButton("Effacer");
		clearBtn.addActionListener(e -> {
			points.clear();
			rebuildCode();
			gridPanel.repaint();
		});
		JButton resetBtn = new JButton("Profil exemple");
		resetBtn.addActionListener(e -> {
			seedDefaultPoints();
			rebuildCode();
			gridPanel.repaint();
		});

		gridBar.add(pad4Btn);
		gridBar.add(alignC1Btn);
		gridBar.add(clearBtn);
		gridBar.add(resetBtn);

		JPanel left = new JPanel(new BorderLayout(4, 4));
		left.setBorder(BorderFactory.createTitledBorder("Grille (r >= 0 sur X, axe de revolution sur Y)"));
		left.add(gridBar, BorderLayout.NORTH);
		left.add(new JScrollPane(gridPanel), BorderLayout.CENTER);
		left.add(statusLabel, BorderLayout.SOUTH);

		codeArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		codeArea.setTabSize(4);

		JPanel right = new JPanel(new BorderLayout(4, 4));
		right.setBorder(BorderFactory.createTitledBorder("Code POV-Ray genere"));
		right.add(new JScrollPane(codeArea), BorderLayout.CENTER);

		JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
		split.setResizeWeight(0.66);
		add(split, BorderLayout.CENTER);

		JButton insertBtn = new JButton("Inserer dans le buffer");
		insertBtn.addActionListener(e -> insertIntoBuffer());
		JButton closeBtn = new JButton("Fermer");
		closeBtn.addActionListener(e -> dispose());

		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
		bottom.add(insertBtn);
		bottom.add(closeBtn);
		add(bottom, BorderLayout.SOUTH);
	}

	private void wireEvents() {
		shapeCombo.addActionListener(e -> {
			syncSplineAvailability();
			rebuildCode();
			gridPanel.repaint();
		});
		splineCombo.addActionListener(e -> {
			rebuildCode();
			gridPanel.repaint();
		});
		declareCheck.addActionListener(e -> rebuildCode());
		nameField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			public void insertUpdate(javax.swing.event.DocumentEvent e) {
				rebuildCode();
			}

			public void removeUpdate(javax.swing.event.DocumentEvent e) {
				rebuildCode();
			}

			public void changedUpdate(javax.swing.event.DocumentEvent e) {
				rebuildCode();
			}
		});
		mirrorPreviewCheck.addActionListener(e -> gridPanel.repaint());
		gridStepSpinner.addChangeListener(e -> gridPanel.repaint());
		maxRadiusSpinner.addChangeListener(e -> gridPanel.repaint());
		maxHeightSpinner.addChangeListener(e -> gridPanel.repaint());
	}

	private void syncSplineAvailability() {
		boolean isSor = shapeCombo.getSelectedItem() == ShapeKind.SOR;
		splineCombo.setEnabled(!isSor);
	}

	private void padBezierToMultipleOf4() {
		if (points.isEmpty()) {
			seedDefaultPoints();
		}
		while (points.size() < 4 || points.size() % 4 != 0) {
			Point2D.Double last = points.get(points.size() - 1);
			points.add(new Point2D.Double(last.x, last.y));
		}
		rebuildCode();
		gridPanel.repaint();
	}

	private void alignBezierJunctionsC1() {
		if (points.size() < 8) {
			return;
		}
		for (int i = 3; i + 2 < points.size(); i += 4) {
			Point2D.Double pPrevHandle = points.get(i - 1);
			Point2D.Double anchor = points.get(i);
			Point2D.Double nextAnchor = points.get(i + 1);
			nextAnchor.setLocation(anchor.x, anchor.y);

			double dx = anchor.x - pPrevHandle.x;
			double dy = anchor.y - pPrevHandle.y;
			double nx = Math.max(0.0, anchor.x + dx);
			double ny = Math.max(0.0, anchor.y + dy);
			points.set(i + 2, new Point2D.Double(nx, ny));
		}
		rebuildCode();
		gridPanel.repaint();
	}

	private boolean isStrictlyMonotonicY() {
		if (points.size() < 2) {
			return true;
		}
		double dir = Math.signum(points.get(1).y - points.get(0).y);
		if (dir == 0.0) {
			return false;
		}
		for (int i = 1; i < points.size(); i++) {
			double d = points.get(i).y - points.get(i - 1).y;
			if (dir > 0 && d <= 0) {
				return false;
			}
			if (dir < 0 && d >= 0) {
				return false;
			}
		}
		return true;
	}

	private boolean isValidBezierCount(int n) {
		return n >= 4 && n % 4 == 0;
	}

	private void rebuildCode() {
		ShapeKind kind = (ShapeKind) shapeCombo.getSelectedItem();
		String spline = (String) splineCombo.getSelectedItem();
		String ident = sanitizeIdent(nameField.getText());
		int n = points.size();

		if (n < 2) {
			statusLabel.setText("Ajoutez au moins 2 points dans la grille.");
			codeArea.setText("// Ajoutez au moins 2 points\n");
			return;
		}

		StringBuilder sb = new StringBuilder();
		if (declareCheck.isSelected()) {
			sb.append("#declare ").append(ident).append(" = ");
		}

		if (kind == ShapeKind.SOR) {
			boolean mono = isStrictlyMonotonicY();
			statusLabel.setText(mono ? "SOR valide : Y strictement monotone (" + n + " points)."
					: "Attention SOR : Y non monotone ou duplique (erreur POV-Ray probable). Passez en lathe.");
			sb.append(kind.keyword).append(" {\n    ").append(n);
			for (Point2D.Double p : points) {
				sb.append(",\n    <").append(fmt(p.x)).append(", ").append(fmt(p.y)).append(">");
			}
			sb.append("\n}\n");
		} else {
			String approxNote = ("quadratic_spline".equals(spline) || "cubic_spline".equals(spline))
					? " — apercu approx. (POV-Ray = reference)"
					: "";

			if ("bezier_spline".equals(spline) && !isValidBezierCount(n)) {
				statusLabel.setText("Erreur Bezier : " + n + " points (multiple de 4 requis : 4, 8, 12...).");
			} else if ("cubic_spline".equals(spline) && n < 4) {
				statusLabel.setText(
						"cubic_spline : au moins 4 points recommandes (points 0 et N-1 = guides)." + approxNote);
			} else if ("quadratic_spline".equals(spline) && n < 3) {
				statusLabel.setText("quadratic_spline : au moins 3 points recommandes (point 0 = guide)." + approxNote);
			} else {
				statusLabel.setText("Lathe " + spline + " (" + n + " points)." + approxNote);
			}
			sb.append(kind.keyword).append(" {\n    ").append(spline).append(" ").append(n);
			for (Point2D.Double p : points) {
				sb.append(",\n    <").append(fmt(p.x)).append(", ").append(fmt(p.y)).append(">");
			}
			sb.append("\n}\n");
		}

		codeArea.setText(sb.toString());
	}

	private void insertIntoBuffer() {
		if (view == null || view.getBuffer() == null) {
			return;
		}
		JEditBuffer buf = view.getBuffer();
		if (!buf.isEditable()) {
			return;
		}
		ShapeKind kind = (ShapeKind) shapeCombo.getSelectedItem();
		String spline = (String) splineCombo.getSelectedItem();
		int n = points.size();

		if (kind == ShapeKind.LATHE && "bezier_spline".equals(spline) && !isValidBezierCount(n)) {
			JOptionPane.showMessageDialog(this,
					"Un lathe en bezier_spline exige un multiple de 4 points (actuellement " + n + ").\n"
							+ "Utilisez 'Completer 4k' avant d'inserer.",
					"Points Bezier invalides", JOptionPane.WARNING_MESSAGE);
			return;
		}
		if (kind == ShapeKind.SOR && !isStrictlyMonotonicY()) {
			int choice = JOptionPane.showConfirmDialog(this,
					"Le profil actuel n'est pas strictement monotone en Y. Inserer quand meme le bloc sor ?",
					"Contrainte SOR", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
			if (choice != JOptionPane.YES_OPTION) {
				return;
			}
		}
		int caret = (view.getTextArea() != null) ? view.getTextArea().getCaretPosition() : buf.getLength();
		buf.beginCompoundEdit();
		try {
			buf.insert(caret, codeArea.getText());
		} finally {
			buf.endCompoundEdit();
		}
		dispose();
	}

	private static String sanitizeIdent(String raw) {
		String s = (raw == null) ? "" : raw.trim().replaceAll("[^A-Za-z0-9_]", "_").replaceAll("_+", "_");
		if (s.isBlank()) {
			return "Obj_Revolution";
		}
		return (Character.isLetter(s.charAt(0)) || s.charAt(0) == '_') ? s : "O_" + s;
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}

	private final class ProfileGridPanel extends JPanel {
		private static final long serialVersionUID = -3198471928374651923L;
		private static final int PAD = 36;
		private int draggedIndex = -1;

		ProfileGridPanel() {
			setBackground(new Color(30, 33, 38));
			setPreferredSize(new Dimension(620, 520));

			addMouseListener(new MouseAdapter() {
				@Override
				public void mousePressed(MouseEvent e) {
					int hit = findPointAt(e.getX(), e.getY());
					if (SwingUtilities.isRightMouseButton(e)) {
						if (hit >= 0) {
							points.remove(hit);
							rebuildCode();
							repaint();
						}
						return;
					}
					if (hit >= 0) {
						draggedIndex = hit;
					} else {
						Point2D.Double world = screenToWorld(e.getX(), e.getY());
						if (world.x >= 0 && world.y >= 0) {
							points.add(snap(world));
							draggedIndex = points.size() - 1;
							rebuildCode();
							repaint();
						}
					}
				}

				@Override
				public void mouseReleased(MouseEvent e) {
					draggedIndex = -1;
				}
			});

			addMouseMotionListener(new MouseMotionAdapter() {
				@Override
				public void mouseDragged(MouseEvent e) {
					if (draggedIndex >= 0 && draggedIndex < points.size()) {
						Point2D.Double world = screenToWorld(e.getX(), e.getY());
						world.x = Math.max(0.0, world.x);
						world.y = Math.max(0.0, world.y);
						points.set(draggedIndex, snap(world));
						rebuildCode();
						repaint();
					}
				}
			});
		}

		private double maxR() {
			return ((Number) maxRadiusSpinner.getValue()).doubleValue();
		}

		private double maxY() {
			return ((Number) maxHeightSpinner.getValue()).doubleValue();
		}

		private double step() {
			return ((Number) gridStepSpinner.getValue()).doubleValue();
		}

		private Point2D.Double snap(Point2D.Double p) {
			double s = Math.max(0.05, step());
			double sx = Math.round(p.x / s) * s;
			double sy = Math.round(p.y / s) * s;
			return new Point2D.Double(Math.max(0.0, sx), Math.max(0.0, sy));
		}

		private int axisX(int w) {
			return mirrorPreviewCheck.isSelected() ? (w / 2) : PAD;
		}

		private Point worldToScreen(Point2D.Double p, int w, int h) {
			int ax = axisX(w);
			int baseY = h - PAD;
			double spanR = mirrorPreviewCheck.isSelected() ? (w / 2.0 - PAD) : (w - 2.0 * PAD);
			double spanY = h - 2.0 * PAD;
			int sx = (int) Math.round(ax + (p.x / Math.max(0.1, maxR())) * spanR);
			int sy = (int) Math.round(baseY - (p.y / Math.max(0.1, maxY())) * spanY);
			return new Point(sx, sy);
		}

		private Point2D.Double screenToWorld(int sx, int sy) {
			int w = getWidth();
			int h = getHeight();
			int ax = axisX(w);
			int baseY = h - PAD;
			double spanR = mirrorPreviewCheck.isSelected() ? (w / 2.0 - PAD) : (w - 2.0 * PAD);
			double spanY = h - 2.0 * PAD;
			double r = ((sx - ax) / Math.max(1.0, spanR)) * maxR();
			double y = ((baseY - sy) / Math.max(1.0, spanY)) * maxY();
			return new Point2D.Double(r, y);
		}

		private int findPointAt(int sx, int sy) {
			int w = getWidth();
			int h = getHeight();
			for (int i = 0; i < points.size(); i++) {
				Point sp = worldToScreen(points.get(i), w, h);
				if (sp.distance(sx, sy) <= 9.0) {
					return i;
				}
			}
			return -1;
		}

		private PointRole roleOf(int index, int total) {
			ShapeKind kind = (ShapeKind) shapeCombo.getSelectedItem();
			if (kind == ShapeKind.SOR) {
				if (index > 0) {
					double dir = Math.signum(points.get(1).y - points.get(0).y);
					double d = points.get(index).y - points.get(index - 1).y;
					if (dir == 0.0 || (dir > 0 && d <= 0) || (dir < 0 && d >= 0)) {
						return PointRole.INVALID_SOR;
					}
				}
				return PointRole.ON_CURVE;
			}

			String spline = (String) splineCombo.getSelectedItem();
			if ("quadratic_spline".equals(spline) && index == 0) {
				return PointRole.GUIDE_ONLY;
			}
			if ("cubic_spline".equals(spline) && (index == 0 || index == total - 1)) {
				return PointRole.GUIDE_ONLY;
			}
			if ("bezier_spline".equals(spline)) {
				int mod = index % 4;
				return (mod == 1 || mod == 2) ? PointRole.BEZIER_HANDLE : PointRole.ON_CURVE;
			}
			return PointRole.ON_CURVE;
		}

		private Point pt(int i, int w, int h, double signX) {
			Point2D.Double p = points.get(i);
			return worldToScreen(new Point2D.Double(signX * p.x, p.y), w, h);
		}

		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			int w = getWidth();
			int h = getHeight();
			int ax = axisX(w);
			int baseY = h - PAD;

			// Grille
			g2.setStroke(new BasicStroke(1f));
			g2.setColor(new Color(48, 53, 61));
			double s = Math.max(0.1, step());
			for (double r = 0; r <= maxR() + 1e-9; r += s) {
				Point pRight = worldToScreen(new Point2D.Double(r, 0), w, h);
				g2.drawLine(pRight.x, PAD, pRight.x, baseY);
				if (mirrorPreviewCheck.isSelected() && r > 0) {
					Point pLeft = worldToScreen(new Point2D.Double(-r, 0), w, h);
					g2.drawLine(pLeft.x, PAD, pLeft.x, baseY);
				}
			}
			for (double y = 0; y <= maxY() + 1e-9; y += s) {
				Point pY = worldToScreen(new Point2D.Double(0, y), w, h);
				g2.drawLine(PAD, pY.y, w - PAD, pY.y);
			}

			// Axes
			g2.setColor(new Color(140, 170, 220));
			g2.drawLine(ax, PAD, ax, baseY);
			g2.drawLine(PAD, baseY, w - PAD, baseY);

			// Courbe
			if (points.size() >= 2) {
				drawCurve(g2, w, h, 1.0, new Color(95, 210, 255), 2.5f);
				if (mirrorPreviewCheck.isSelected()) {
					drawCurve(g2, w, h, -1.0, new Color(95, 210, 255, 110), 1.5f);
				}
			}

			// Points de controle selon leur role
			for (int i = 0; i < points.size(); i++) {
				Point sp = worldToScreen(points.get(i), w, h);
				PointRole role = roleOf(i, points.size());
				boolean dragging = (i == draggedIndex);

				if (role == PointRole.GUIDE_ONLY) {
					g2.setColor(new Color(195, 200, 210));
					g2.setStroke(new BasicStroke(2f));
					g2.drawOval(sp.x - 5, sp.y - 5, 10, 10);
				} else if (role == PointRole.BEZIER_HANDLE) {
					g2.setColor(dragging ? Color.YELLOW : new Color(255, 195, 80));
					int[] xs = { sp.x, sp.x + 6, sp.x, sp.x - 6 };
					int[] ys = { sp.y - 6, sp.y, sp.y + 6, sp.y };
					g2.fillPolygon(xs, ys, 4);
				} else {
					g2.setColor(dragging ? Color.YELLOW
							: (role == PointRole.INVALID_SOR ? new Color(235, 70, 70) : new Color(255, 145, 70)));
					g2.fillOval(sp.x - 5, sp.y - 5, 10, 10);
				}

				g2.setColor(Color.WHITE);
				g2.drawString(String.valueOf(i), sp.x + 7, sp.y - 5);
			}

			g2.dispose();
		}

		private void drawCurve(Graphics2D g2, int w, int h, double signX, Color color, float strokeWidth) {
			int n = points.size();
			ShapeKind kind = (ShapeKind) shapeCombo.getSelectedItem();
			String spline = (String) splineCombo.getSelectedItem();

			g2.setColor(color);
			g2.setStroke(new BasicStroke(strokeWidth));

			if (kind == ShapeKind.LATHE && "bezier_spline".equals(spline)) {
				drawBezierSegments(g2, w, h, signX, color, strokeWidth);
				return;
			}
			if (kind == ShapeKind.LATHE && "cubic_spline".equals(spline) && n >= 4) {
				drawCatmullRom(g2, w, h, signX, 1, n - 2);
				drawGuideLinks(g2, w, h, signX, 0, 1, n - 2, n - 1);
				drawEndClosure(g2, w, h, signX, n);
				return;
			}
			if (kind == ShapeKind.LATHE && "quadratic_spline".equals(spline) && n >= 3) {
				drawQuadraticSegments(g2, w, h, signX, color, strokeWidth);
				drawEndClosure(g2, w, h, signX, n);
				return;
			}

			Path2D path = new Path2D.Double();
			for (int i = 0; i < n; i++) {
				Point sp = worldToScreen(new Point2D.Double(signX * points.get(i).x, points.get(i).y), w, h);
				if (i == 0) {
					path.moveTo(sp.x, sp.y);
				} else {
					path.lineTo(sp.x, sp.y);
				}
			}
			g2.draw(path);
		}

		private void drawEndClosure(Graphics2D g2, int w, int h, double signX, int n) {
			if (n < 2) {
				return;
			}
			Point2D.Double prev = points.get(n - 2);
			Point2D.Double last = points.get(n - 1);

			Point pPrev = worldToScreen(new Point2D.Double(signX * prev.x, prev.y), w, h);
			Point pLast = worldToScreen(new Point2D.Double(signX * last.x, last.y), w, h);

			Stroke closureStroke = new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f,
					new float[] { 4f, 4f }, 0f);
			g2.setStroke(closureStroke);
			g2.setColor(new Color(145, 225, 255, 150));
			g2.drawLine(pPrev.x, pPrev.y, pLast.x, pLast.y);
		}

		private void drawBezierSegments(Graphics2D g2, int w, int h, double signX, Color color, float strokeWidth) {
			int n = points.size();
			Stroke handleStroke = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f,
					new float[] { 4f, 4f }, 0f);
			Stroke curveStroke = new BasicStroke(strokeWidth);

			for (int i = 0; i + 3 < n; i += 4) {
				Point p0 = pt(i, w, h, signX);
				Point p1 = pt(i + 1, w, h, signX);
				Point p2 = pt(i + 2, w, h, signX);
				Point p3 = pt(i + 3, w, h, signX);

				g2.setStroke(handleStroke);
				g2.setColor(new Color(255, 195, 80, 140));
				g2.drawLine(p0.x, p0.y, p1.x, p1.y);
				g2.drawLine(p3.x, p3.y, p2.x, p2.y);

				Path2D seg = new Path2D.Double();
				seg.moveTo(p0.x, p0.y);
				seg.curveTo(p1.x, p1.y, p2.x, p2.y, p3.x, p3.y);
				g2.setStroke(curveStroke);
				g2.setColor(color);
				g2.draw(seg);
			}
		}

		private void drawQuadraticSegments(Graphics2D g2, int w, int h, double signX, Color color, float strokeWidth) {
			int n = points.size();
			if (n < 3) {
				return;
			}

			// Guide d'entrée (0 -> 1) uniquement à titre indicatif
			Stroke guideStroke = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f,
					new float[] { 3f, 5f }, 0f);
			Point g0 = pt(0, w, h, signX);
			Point p1 = pt(1, w, h, signX);
			g2.setStroke(guideStroke);
			g2.setColor(new Color(195, 200, 210, 120));
			g2.drawLine(g0.x, g0.y, p1.x, p1.y);

			// Spline quadratique uniforme (B-spline quadratique sur les points 0..n-1)
			Path2D path = new Path2D.Double();
			boolean started = false;
			int steps = 24;

			for (int i = 0; i + 2 < n; i++) {
				Point2D.Double p0 = points.get(i);
				Point2D.Double p1w = points.get(i + 1);
				Point2D.Double p2 = points.get(i + 2);

				for (int s = 0; s <= steps; s++) {
					double t = s / (double) steps;
					double t2 = t * t;
					double b0 = 0.5 * (1.0 - t) * (1.0 - t);
					double b1 = 0.5 * (-2.0 * t2 + 2.0 * t + 1.0);
					double b2 = 0.5 * t2;

					double x = b0 * p0.x + b1 * p1w.x + b2 * p2.x;
					double y = b0 * p0.y + b1 * p1w.y + b2 * p2.y;

					Point sp = worldToScreen(new Point2D.Double(signX * x, y), w, h);
					if (!started) {
						path.moveTo(sp.x, sp.y);
						started = true;
					} else {
						path.lineTo(sp.x, sp.y);
					}
				}
			}

			g2.setStroke(new BasicStroke(strokeWidth));
			g2.setColor(color);
			g2.draw(path);
		}

		private void drawCatmullRom(Graphics2D g2, int w, int h, double signX, int startIdx, int endIdx) {
			if (endIdx - startIdx < 1) {
				return;
			}
			Path2D path = new Path2D.Double();
			int steps = 20;
			boolean started = false;

			for (int i = startIdx; i < endIdx; i++) {
				Point2D.Double p0 = points.get(Math.max(0, i - 1));
				Point2D.Double p1 = points.get(i);
				Point2D.Double p2 = points.get(i + 1);
				Point2D.Double p3 = points.get(Math.min(points.size() - 1, i + 2));

				for (int s = 0; s <= steps; s++) {
					double t = s / (double) steps;
					double t2 = t * t;
					double t3 = t2 * t;
					double x = 0.5 * ((2 * p1.x) + (-p0.x + p2.x) * t + (2 * p0.x - 5 * p1.x + 4 * p2.x - p3.x) * t2
							+ (-p0.x + 3 * p1.x - 3 * p2.x + p3.x) * t3);
					double y = 0.5 * ((2 * p1.y) + (-p0.y + p2.y) * t + (2 * p0.y - 5 * p1.y + 4 * p2.y - p3.y) * t2
							+ (-p0.y + 3 * p1.y - 3 * p2.y + p3.y) * t3);
					Point sp = worldToScreen(new Point2D.Double(signX * x, y), w, h);
					if (!started) {
						path.moveTo(sp.x, sp.y);
						started = true;
					} else {
						path.lineTo(sp.x, sp.y);
					}
				}
			}
			g2.draw(path);
		}

		private void drawGuideLinks(Graphics2D g2, int w, int h, double signX, int gStart, int pStart, int pEnd,
				int gEnd) {
			Stroke dash = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f, new float[] { 2f, 6f },
					0f);
			g2.setStroke(dash);
			g2.setColor(new Color(175, 185, 200, 95));
			Point gs = pt(gStart, w, h, signX);
			Point ps = pt(pStart, w, h, signX);
			Point pe = pt(pEnd, w, h, signX);
			Point ge = pt(gEnd, w, h, signX);
			g2.drawLine(gs.x, gs.y, ps.x, ps.y);
			g2.drawLine(pe.x, pe.y, ge.x, ge.y);
		}
	}
}