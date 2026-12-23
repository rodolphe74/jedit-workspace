package org.rodoco.jedit.plugins.povray.lsystem;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Window;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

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

/**
 * Generateur procedural botanique 3D inspire d'OpenAlea / PlantGL (L-Py) en
 * 100% pur Java. Exporte un maillage tubulaire lisse (Sweep/Extrusion -> mesh2)
 * pour le corps et un maillage de limbes/folioles courbes (mesh2) pour le
 * feuillage.
 */
public final class PovLSysAlphabetDialog extends JDialog {

	private static final long serialVersionUID = 89123409812345001L;

	private enum OutputGeometryMode {
		MESH2_SMOOTH("Maillage lisse PlantGL (mesh2 sweep + limbes)"),
		BLOB_BODY_MESH_LEAVES("Corps Blob organique + Feuilles mesh2"),
		UNION_SEGMENTS("Union cylindres/spheres + Feuilles mesh2");

		final String label;

		OutputGeometryMode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static final class Vec3 {
		final double x, y, z;

		Vec3(double x, double y, double z) {
			this.x = x;
			this.y = y;
			this.z = z;
		}

		Vec3 add(Vec3 o) {
			return new Vec3(x + o.x, y + o.y, z + o.z);
		}

		Vec3 sub(Vec3 o) {
			return new Vec3(x - o.x, y - o.y, z - o.z);
		}

		Vec3 scale(double s) {
			return new Vec3(x * s, y * s, z * s);
		}

		double dot(Vec3 o) {
			return x * o.x + y * o.y + z * o.z;
		}

		Vec3 cross(Vec3 o) {
			return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
		}

		double length() {
			return Math.hypot(x, Math.hypot(y, z));
		}

		Vec3 normalize() {
			double len = length();
			if (len < 1e-9) {
				return new Vec3(0.0, 1.0, 0.0);
			}
			return new Vec3(x / len, y / len, z / len);
		}

		/** Rotation de Rodrigues autour d'un axe unitaire. */
		Vec3 rotateAround(Vec3 axis, double deg) {
			double rad = Math.toRadians(deg);
			double c = Math.cos(rad);
			double s = Math.sin(rad);
			Vec3 k = axis.normalize();
			Vec3 term1 = this.scale(c);
			Vec3 term2 = k.cross(this)
				.scale(s);
			Vec3 term3 = k.scale(k.dot(this) * (1.0 - c));
			return term1.add(term2)
				.add(term3);
		}
	}

	/**
	 * Etat de la tortue PlantGL / L-Py : position P et repere orthonorme (H, L, U).
	 * H = Heading (direction de croissance), L = Left, U = Up (normale dorsale).
	 */
	private static final class TurtleState {
		Vec3 pos;
		Vec3 h;
		Vec3 l;
		Vec3 u;
		double stepScale;
		double radius;
		int order;

		TurtleState(Vec3 pos, Vec3 h, Vec3 l, Vec3 u, double stepScale, double radius, int order) {
			this.pos = pos;
			this.h = h;
			this.l = l;
			this.u = u;
			this.stepScale = stepScale;
			this.radius = radius;
			this.order = order;
		}

		TurtleState copy() {
			return new TurtleState(pos, h, l, u, stepScale, radius, order);
		}

		void orthonormalize() {
			h = h.normalize();
			u = u.sub(h.scale(u.dot(h)))
				.normalize();
			if (u.length() < 1e-6) {
				Vec3 ref = (Math.abs(h.y) < 0.9) ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
				u = ref.sub(h.scale(ref.dot(h)))
					.normalize();
			}
			l = u.cross(h)
				.normalize();
			u = h.cross(l)
				.normalize();
		}

		void yaw(double deg) {
			h = h.rotateAround(u, deg);
			l = l.rotateAround(u, deg);
			orthonormalize();
		}

		void pitch(double deg) {
			h = h.rotateAround(l, deg);
			u = u.rotateAround(l, deg);
			orthonormalize();
		}

		void roll(double deg) {
			l = l.rotateAround(h, deg);
			u = u.rotateAround(h, deg);
			orthonormalize();
		}

		/** Oriente l'axe L a l'horizontale (symbole '$' de PlantGL/L-Py). */
		void rollToHorizontal() {
			Vec3 worldUp = new Vec3(0.0, 1.0, 0.0);
			Vec3 newL = worldUp.cross(h);
			if (newL.length() > 1e-5) {
				l = newL.normalize();
				u = h.cross(l)
					.normalize();
			}
		}

		/** Applique un vecteur de tropisme (gravite / phototropisme) sur H. */
		void applyTropism(Vec3 tropismDir, double elasticity) {
			if (Math.abs(elasticity) < 1e-7 || tropismDir.length() < 1e-7) {
				return;
			}
			Vec3 torque = h.cross(tropismDir);
			double sinAngle = torque.length();
			if (sinAngle > 1e-7) {
				double bendDeg = Math.toDegrees(elasticity * sinAngle);
				Vec3 axis = torque.normalize();
				h = h.rotateAround(axis, bendDeg);
				l = l.rotateAround(axis, bendDeg);
				u = u.rotateAround(axis, bendDeg);
				orthonormalize();
			}
		}
	}

	private static final class AxisNode {
		final Vec3 pos;
		final Vec3 h;
		final Vec3 l;
		final Vec3 u;
		final double radius;

		AxisNode(Vec3 pos, Vec3 h, Vec3 l, Vec3 u, double radius) {
			this.pos = pos;
			this.h = h;
			this.l = l;
			this.u = u;
			this.radius = radius;
		}
	}

	private static final class BranchAxis {
		final List<AxisNode> nodes = new ArrayList<>();
	}

	private static final class LeafBlade {
		final Vec3 origin;
		final Vec3 h;
		final Vec3 l;
		final Vec3 u;
		final double length;
		final double width;
		final double foldAngleDeg;
		final double archAngleDeg;

		LeafBlade(Vec3 origin, Vec3 h, Vec3 l, Vec3 u, double length, double width, double foldAngleDeg,
				double archAngleDeg) {
			this.origin = origin;
			this.h = h;
			this.l = l;
			this.u = u;
			this.length = length;
			this.width = width;
			this.foldAngleDeg = foldAngleDeg;
			this.archAngleDeg = archAngleDeg;
		}
	}

	private final View view;

	private final JTextField objectNameField = new JTextField("Plant_Fougere", 14);
	private final JTextField incFileNameField = new JTextField("plant_fougere.inc", 16);
	private final JTextField axiomField = new JTextField("A", 14);
	private final JSpinner depthSpinner = new JSpinner(new SpinnerNumberModel(7, 1, 11, 1));
	private final JComboBox<OutputGeometryMode> outputModeCombo = new JComboBox<>(OutputGeometryMode.values());

	private final JSpinner stepLengthSpinner = new JSpinner(new SpinnerNumberModel(0.42, 0.05, 5.0, 0.02));
	private final JSpinner baseRadiusSpinner = new JSpinner(new SpinnerNumberModel(0.026, 0.002, 0.5, 0.002));
	private final JSpinner radiusDecaySpinner = new JSpinner(new SpinnerNumberModel(0.92, 0.50, 1.0, 0.01));
	private final JSpinner radialSidesSpinner = new JSpinner(new SpinnerNumberModel(8, 4, 16, 1));

	private final JSpinner tropismYSpinner = new JSpinner(new SpinnerNumberModel(-0.35, -2.0, 2.0, 0.05));
	private final JSpinner elasticitySpinner = new JSpinner(new SpinnerNumberModel(0.16, 0.0, 1.0, 0.02));
	private final JSpinner jitterDegSpinner = new JSpinner(new SpinnerNumberModel(3.5, 0.0, 25.0, 0.5));
	private final JSpinner seedSpinner = new JSpinner(new SpinnerNumberModel(42, 1, 99999, 1));

	private final JCheckBox leavesEnabledCheck = new JCheckBox("Generer limbes/folioles (~)", true);
	private final JSpinner leafLengthSpinner = new JSpinner(new SpinnerNumberModel(0.32, 0.02, 3.0, 0.02));
	private final JSpinner leafWidthSpinner = new JSpinner(new SpinnerNumberModel(0.11, 0.01, 1.5, 0.01));

	private final JTextField bodyTextureField = new JTextField(
			"pigment { granite color_map { [0 rgb <0.16,0.28,0.09>] [1 rgb <0.30,0.44,0.14>] } scale <0.1,1.4,0.1> } "
					+ "normal { bumps 0.22 scale 0.06 } finish { ambient 0.12 diffuse 0.74 }",
			46);
	private final JTextField leafTextureField = new JTextField(
			"pigment { bozo color_map { [0 rgb <0.10,0.46,0.14>] [0.6 rgb <0.22,0.62,0.18>] [1 rgb <0.34,0.72,0.22>] } scale 0.35 } "
					+ "normal { ripples 0.12 scale 0.08 } finish { ambient 0.15 diffuse 0.78 specular 0.10 roughness 0.08 }",
			46);

	private final JTextArea rulesArea = new JTextArea(12, 46);
	private final JTextArea previewArea = new JTextArea(16, 46);
	private final JLabel statusLabel = new JLabel(" ");

	public static void showDialog(View view) {
		Window win = (view != null) ? SwingUtilities.getWindowAncestor(view) : null;
		java.awt.Frame owner = (win instanceof java.awt.Frame) ? (java.awt.Frame) win : null;
		PovLSysAlphabetDialog dlg = new PovLSysAlphabetDialog(owner, view);
		dlg.setVisible(true);
	}

	private PovLSysAlphabetDialog(java.awt.Frame owner, View view) {
		super(owner, "Generateur Botanique 3D", true);
		this.view = view;

		buildUi();
		loadFernPreset();
		generatePreview();

		setSize(1280, 800);
		setLocationRelativeTo(owner);
	}

	private void buildUi() {
		setLayout(new BorderLayout(8, 8));
		((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JPanel topStack = new JPanel(new GridLayout(4, 1, 4, 4));

		JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
		row1.add(new JLabel("Objet :"));
		row1.add(objectNameField);
		row1.add(new JLabel("Fichier .inc :"));
		row1.add(incFileNameField);
		row1.add(new JLabel("Axiome :"));
		row1.add(axiomField);
		row1.add(new JLabel("Iterations :"));
		row1.add(depthSpinner);
		row1.add(outputModeCombo);

		JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
		row2.add(new JLabel("Pas F :"));
		row2.add(stepLengthSpinner);
		row2.add(new JLabel("Rayon base :"));
		row2.add(baseRadiusSpinner);
		row2.add(new JLabel("Effilement :"));
		row2.add(radiusDecaySpinner);
		row2.add(new JLabel("Cotes tube :"));
		row2.add(radialSidesSpinner);
		row2.add(new JLabel("Tropisme Y :"));
		row2.add(tropismYSpinner);
		row2.add(new JLabel("Elasticite :"));
		row2.add(elasticitySpinner);

		JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
		row3.add(leavesEnabledCheck);
		row3.add(new JLabel("Long. feuille :"));
		row3.add(leafLengthSpinner);
		row3.add(new JLabel("Larg. feuille :"));
		row3.add(leafWidthSpinner);
		row3.add(new JLabel("Jitter (deg) :"));
		row3.add(jitterDegSpinner);
		row3.add(new JLabel("Graine :"));
		row3.add(seedSpinner);

		JPanel row4 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
		row4.add(new JLabel("Texture corps :"));
		row4.add(bodyTextureField);
		row4.add(new JLabel("Texture feuilles :"));
		row4.add(leafTextureField);

		topStack.add(row1);
		topStack.add(row2);
		topStack.add(row3);
		topStack.add(row4);
		add(topStack, BorderLayout.NORTH);

		JPanel presetBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
		JButton fernBtn = new JButton("1. Fougere 3D");
		fernBtn.addActionListener(e -> {
			loadFernPreset();
			generatePreview();
		});

		JButton treeBtn = new JButton("2. Arbre feuillu");
		treeBtn.addActionListener(e -> {
			loadTreePreset();
			generatePreview();
		});

		JButton coniferBtn = new JButton("3. Conifere");
		coniferBtn.addActionListener(e -> {
			loadConiferPreset();
			generatePreview();
		});

		JButton coralBtn = new JButton("4. Corail / Arbuste");
		coralBtn.addActionListener(e -> {
			loadCoralPreset();
			generatePreview();
		});

		JButton hilbertBtn = new JButton("5. Hilbert 3D");
		hilbertBtn.addActionListener(e -> {
			loadHilbertPreset();
			generatePreview();
		});

		JButton evalBtn = new JButton("Calculer maillage");
		evalBtn.addActionListener(e -> generatePreview());

		presetBar.add(fernBtn);
		presetBar.add(treeBtn);
		presetBar.add(coniferBtn);
		presetBar.add(coralBtn);
		presetBar.add(hilbertBtn);
		presetBar.add(evalBtn);

		rulesArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		previewArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		previewArea.setEditable(false);

		JPanel left = new JPanel(new BorderLayout(4, 4));
		left.setBorder(BorderFactory.createTitledBorder(
				"Grammaire L-System PlantGL : F(avancer) +(yaw) -(yaw) &(pitch) ^(pitch) /(roll) \\(roll) |(180) $(horiz) !(echelle) ~(feuille) [ ]"));
		left.add(presetBar, BorderLayout.NORTH);
		left.add(new JScrollPane(rulesArea), BorderLayout.CENTER);
		left.add(statusLabel, BorderLayout.SOUTH);

		JPanel right = new JPanel(new BorderLayout(4, 4));
		right.setBorder(BorderFactory.createTitledBorder("Apercu code POV-Ray (.inc)"));
		right.add(new JScrollPane(previewArea), BorderLayout.CENTER);

		JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
		split.setResizeWeight(0.48);
		add(split, BorderLayout.CENTER);

		JButton writeAndIncludeBtn = new JButton("Generer .inc et inserer #include");
		writeAndIncludeBtn.addActionListener(e -> writeIncAndInsertInclude());

		JButton closeBtn = new JButton("Fermer");
		closeBtn.addActionListener(e -> dispose());

		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
		bottom.add(writeAndIncludeBtn);
		bottom.add(closeBtn);
		add(bottom, BorderLayout.SOUTH);
	}

	private void loadFernPreset() {
		objectNameField.setText("Plant_Fougere");
		incFileNameField.setText("plant_fougere.inc");
		axiomField.setText("!(1.15)A");
		depthSpinner.setValue(8);
		outputModeCombo.setSelectedItem(OutputGeometryMode.MESH2_SMOOTH);

		stepLengthSpinner.setValue(0.36);
		baseRadiusSpinner.setValue(0.024);
		radiusDecaySpinner.setValue(0.93);
		radialSidesSpinner.setValue(8);
		tropismYSpinner.setValue(-0.42);
		elasticitySpinner.setValue(0.14);
		jitterDegSpinner.setValue(2.5);

		leavesEnabledCheck.setSelected(true);
		leafLengthSpinner.setValue(0.28);
		leafWidthSpinner.setValue(0.095);

		bodyTextureField.setText(
				"pigment { granite color_map { [0 rgb <0.16,0.28,0.09>] [1 rgb <0.30,0.44,0.14>] } scale <0.1,1.4,0.1> } "
						+ "normal { bumps 0.22 scale 0.06 } finish { ambient 0.12 diffuse 0.74 }");
		leafTextureField.setText(
				"pigment { bozo color_map { [0 rgb <0.10,0.46,0.14>] [0.6 rgb <0.22,0.62,0.18>] [1 rgb <0.34,0.72,0.22>] } scale 0.35 } "
						+ "normal { ripples 0.12 scale 0.08 } finish { ambient 0.15 diffuse 0.78 specular 0.10 roughness 0.08 }");

		rulesArea.setText("# Fronde de fougere : rachis arque + pennes bilaterales garnies de folioles (~)\n"
				+ "A = F(0.9)[+(58)$(0.62)L][-(58)$(0.62)R]&(4.5)!(0.92)A\n" + "L = F(0.75)[+(48)~][-(48)~]!(0.86)B\n"
				+ "R = F(0.75)[+(48)~][-(48)~]!(0.86)B\n" + "B = F(0.70)[+(44)~][-(44)~]!(0.84)C\n"
				+ "C = F(0.65)[+(40)~][-(40)~]~(0.85)\n" + "F = F\n");
	}

	private void loadTreePreset() {
		objectNameField.setText("Plant_Arbre");
		incFileNameField.setText("plant_arbre.inc");
		axiomField.setText("!(1.3)T");
		depthSpinner.setValue(6);
		outputModeCombo.setSelectedItem(OutputGeometryMode.MESH2_SMOOTH);

		stepLengthSpinner.setValue(0.68);
		baseRadiusSpinner.setValue(0.085);
		radiusDecaySpinner.setValue(0.86);
		radialSidesSpinner.setValue(10);
		tropismYSpinner.setValue(-0.18);
		elasticitySpinner.setValue(0.08);
		jitterDegSpinner.setValue(6.5);

		leavesEnabledCheck.setSelected(true);
		leafLengthSpinner.setValue(0.36);
		leafWidthSpinner.setValue(0.22);

		bodyTextureField.setText(
				"pigment { wood turbulence 0.35 color_map { [0 rgb <0.22,0.13,0.07>] [1 rgb <0.38,0.25,0.14>] } scale <0.12,1.2,0.12> } "
						+ "normal { wrinkles 0.45 scale 0.08 } finish { ambient 0.10 diffuse 0.72 }");
		leafTextureField.setText(
				"pigment { bozo color_map { [0 rgb <0.12,0.42,0.12>] [0.5 rgb <0.20,0.56,0.16>] [1 rgb <0.36,0.64,0.18>] } scale 0.4 } "
						+ "finish { ambient 0.14 diffuse 0.78 specular 0.08 }");

		rulesArea.setText("# Arbre feuillu avec phyllotaxie spiralee (137.5 deg) et bouquets terminaux\n"
				+ "T = F(1.1)[&(32)!(0.72)B]/(137.5)[&(35)!(0.70)B]/(137.5)!(0.85)T\n"
				+ "B = F(0.9)[+(34)!(0.74)W][-(32)!(0.74)W]/(137.5)!(0.82)B\n"
				+ "W = F(0.7)[+(35)~][-(35)~]/(90)[&(28)~]~(1.1)\n");
	}

	private void loadConiferPreset() {
		objectNameField.setText("Plant_Conifere");
		incFileNameField.setText("plant_conifere.inc");
		axiomField.setText("!(1.15)K");
		depthSpinner.setValue(6);
		outputModeCombo.setSelectedItem(OutputGeometryMode.MESH2_SMOOTH);

		stepLengthSpinner.setValue(0.52);
		baseRadiusSpinner.setValue(0.042);
		radiusDecaySpinner.setValue(0.93);
		radialSidesSpinner.setValue(8);
		tropismYSpinner.setValue(-0.18);
		elasticitySpinner.setValue(0.06);
		jitterDegSpinner.setValue(2.0);

		leavesEnabledCheck.setSelected(true);
		leafLengthSpinner.setValue(0.38);
		leafWidthSpinner.setValue(0.10);

		bodyTextureField
			.setText("pigment { granite color_map { [0 rgb <0.22,0.13,0.07>] [1 rgb <0.34,0.21,0.12>] } scale 0.25 } "
					+ "normal { bumps 0.4 scale 0.05 } finish { ambient 0.10 diffuse 0.70 }");
		leafTextureField
			.setText("pigment { bozo color_map { [0 rgb <0.06,0.24,0.10>] [1 rgb <0.13,0.36,0.15>] } scale 0.22 } "
					+ "finish { ambient 0.12 diffuse 0.74 }");

		rulesArea.setText("# Conifere : fleche fine + verticilles etages et branches denses en aiguilles\n"
				+ "K = F(0.95)[&(62)$(0.72)V]/(137.5)[&(58)$(0.68)V]/(137.5)[&(54)$(0.64)V]!(0.92)K\n"
				+ "V = ~(0.7)[+(48)~(0.8)][-(48)~(0.8)]F(0.85)[+(44)~(0.85)][-(44)~(0.85)]!(0.86)W\n"
				+ "W = ~(0.75)[+(40)~(0.85)][-(40)~(0.85)]F(0.75)[+(35)~(0.9)][-(35)~(0.9)]~(0.95)\n");
	}

	private void loadCoralPreset() {
		objectNameField.setText("Plant_Corail");
		incFileNameField.setText("plant_corail.inc");
		axiomField.setText("!(1.2)C");
		depthSpinner.setValue(5);
		outputModeCombo.setSelectedItem(OutputGeometryMode.BLOB_BODY_MESH_LEAVES);

		stepLengthSpinner.setValue(0.45);
		baseRadiusSpinner.setValue(0.065);
		radiusDecaySpinner.setValue(0.82);
		radialSidesSpinner.setValue(8);
		tropismYSpinner.setValue(0.25);
		elasticitySpinner.setValue(0.10);
		jitterDegSpinner.setValue(8.0);

		leavesEnabledCheck.setSelected(false);
		leafLengthSpinner.setValue(0.18);
		leafWidthSpinner.setValue(0.12);

		bodyTextureField.setText(
				"pigment { bozo color_map { [0 rgb <0.78,0.28,0.24>] [0.6 rgb <0.92,0.46,0.34>] [1 rgb <0.98,0.72,0.52>] } scale 0.3 } "
						+ "normal { dents 0.35 scale 0.04 } finish { ambient 0.16 diffuse 0.78 specular 0.15 }");
		leafTextureField.setText("pigment { color rgb <0.98,0.76,0.42> } finish { ambient 0.18 diffuse 0.75 }");

		rulesArea.setText("# Corail dichotome : bifurcation 3D dense\n"
				+ "C = F(0.85)[+(28)&(22)!(0.78)C][-(26)^(24)!(0.78)C]/(110)[&(30)!(0.75)C]\n");
	}

	private void loadHilbertPreset() {
		objectNameField.setText("Hilbert_3D");
		incFileNameField.setText("hilbert_3d.inc");
		axiomField.setText("A");
		depthSpinner.setValue(3);
		outputModeCombo.setSelectedItem(OutputGeometryMode.UNION_SEGMENTS);

		stepLengthSpinner.setValue(1.0);
		baseRadiusSpinner.setValue(0.11);
		radiusDecaySpinner.setValue(1.0);
		radialSidesSpinner.setValue(6);
		tropismYSpinner.setValue(0.0);
		elasticitySpinner.setValue(0.0);
		jitterDegSpinner.setValue(0.0);

		leavesEnabledCheck.setSelected(false);
		leafLengthSpinner.setValue(0.1);
		leafWidthSpinner.setValue(0.05);

		bodyTextureField.setText(
				"pigment { color rgb <0.22, 0.58, 0.86> } finish { ambient 0.20 diffuse 0.78 specular 0.25 roughness 0.05 }");

		rulesArea.setText("# Hilbert 3D (grammaire CB)\n" + "A = B-F+CFC+F-D&F^D-F+&&CFC+F+B//\n"
				+ "B = A&F^CFB^F^D^^-F-D^|F^B|FC^F^A//\n" + "C = |D^|F^B-F+C^F^A&&FA&F^C+F+B^F^D//\n"
				+ "D = |CFB-F+B|FA&F^A&&FB-F+B|FC//\n");
	}

	private Map<Character, String> parseProductions() {
		Map<Character, String> rules = new HashMap<>();
		String[] lines = rulesArea.getText()
			.split("\\R");
		for (String raw : lines) {
			String line = raw.trim();
			if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
				continue;
			}
			int eq = line.indexOf('=');
			if (eq < 1) {
				throw new IllegalArgumentException("Regle invalide (attendu Symbole = Chaine) : " + line);
			}
			String lhs = line.substring(0, eq)
				.trim();
			if (lhs.length() != 1) {
				throw new IllegalArgumentException("Le membre gauche doit etre un caractere unique : " + lhs);
			}
			String rhs = line.substring(eq + 1)
				.trim();
			rules.put(lhs.charAt(0), rhs);
		}
		return rules;
	}

	/**
	 * Reecriture L-System parametrique : preserve les arguments '(val)' apres un
	 * symbole reecrit.
	 */
	private String rewriteLSystem(String axiom, Map<Character, String> rules, int iterations) {
		String current = axiom;
		for (int it = 0; it < iterations; it++) {
			StringBuilder next = new StringBuilder(current.length() * 3);
			int i = 0;
			while (i < current.length()) {
				char c = current.charAt(i);
				String param = null;
				int nextIdx = i + 1;
				if (nextIdx < current.length() && current.charAt(nextIdx) == '(') {
					int close = current.indexOf(')', nextIdx + 1);
					if (close > nextIdx) {
						param = current.substring(nextIdx, close + 1);
						nextIdx = close + 1;
					}
				}
				String replacement = rules.get(c);
				if (replacement != null) {
					next.append(replacement);
					if (param != null && !replacement.isEmpty()
							&& (nextIdx == i + 1 || replacement.charAt(replacement.length() - 1) != ')')) {
						// Conserve le parametre uniquement si le remplacement est un symbole nu (ex. F
						// -> F)
						if (replacement.length() == 1) {
							next.append(param);
						}
					}
				} else {
					next.append(c);
					if (param != null) {
						next.append(param);
					}
				}
				if (next.length() > 300_000) {
					throw new IllegalStateException(
							"Chaine L-System trop longue (> 300 000 caracteres). Reduisez les iterations.");
				}
				i = nextIdx;
			}
			current = next.toString();
		}
		return current;
	}

	private static final class ParsedToken {
		final char symbol;
		final Double param;
		final int nextIndex;

		ParsedToken(char symbol, Double param, int nextIndex) {
			this.symbol = symbol;
			this.param = param;
			this.nextIndex = nextIndex;
		}
	}

	private static ParsedToken readToken(String word, int index) {
		char c = word.charAt(index);
		int pos = index + 1;
		Double val = null;
		if (pos < word.length() && word.charAt(pos) == '(') {
			int close = word.indexOf(')', pos + 1);
			if (close > pos) {
				String numStr = word.substring(pos + 1, close)
					.trim();
				if (!numStr.isEmpty()) {
					val = Double.parseDouble(numStr);
				}
				pos = close + 1;
			}
		}
		return new ParsedToken(c, val, pos);
	}

	private void interpretTurtle(String word, List<BranchAxis> axes, List<LeafBlade> leaves) {
		double baseStep = ((Number) stepLengthSpinner.getValue()).doubleValue();
		double baseRadius = ((Number) baseRadiusSpinner.getValue()).doubleValue();
		double radiusDecay = ((Number) radiusDecaySpinner.getValue()).doubleValue();
		double tropY = ((Number) tropismYSpinner.getValue()).doubleValue();
		double elasticity = ((Number) elasticitySpinner.getValue()).doubleValue();
		double jitterDeg = ((Number) jitterDegSpinner.getValue()).doubleValue();
		long seed = ((Number) seedSpinner.getValue()).longValue();
		boolean leavesEnabled = leavesEnabledCheck.isSelected();
		double baseLeafLen = ((Number) leafLengthSpinner.getValue()).doubleValue();
		double baseLeafWid = ((Number) leafWidthSpinner.getValue()).doubleValue();

		boolean isHilbertGrid = "Hilbert_3D".equals(objectNameField.getText()
			.trim()) && Math.abs(jitterDeg) < 1e-9 && Math.abs(tropY) < 1e-9;
		double defaultYaw = isHilbertGrid ? 90.0 : 25.0;
		double defaultPitch = isHilbertGrid ? 90.0 : 20.0;
		double defaultRoll = isHilbertGrid ? 90.0 : 30.0;

		Random rng = new Random(seed);
		Vec3 tropismVec = new Vec3(0.0, tropY, 0.0);

		TurtleState turtle = new TurtleState(new Vec3(0.0, 0.0, 0.0), new Vec3(0.0, 1.0, 0.0), new Vec3(-1.0, 0.0, 0.0),
				new Vec3(0.0, 0.0, 1.0), 1.0, baseRadius, 0);

		Deque<TurtleState> stack = new ArrayDeque<>();
		Deque<BranchAxis> axisStack = new ArrayDeque<>();

		BranchAxis currentAxis = new BranchAxis();
		currentAxis.nodes.add(new AxisNode(turtle.pos, turtle.h, turtle.l, turtle.u, turtle.radius));
		axes.add(currentAxis);

		int i = 0;
		while (i < word.length()) {
			ParsedToken tok = readToken(word, i);
			i = tok.nextIndex;
			char c = tok.symbol;
			double p = (tok.param != null) ? tok.param.doubleValue() : Double.NaN;

			switch (c) {
			case '[':
				stack.push(turtle.copy());
				axisStack.push(currentAxis);
				turtle.order++;
				currentAxis = new BranchAxis();
				currentAxis.nodes.add(new AxisNode(turtle.pos, turtle.h, turtle.l, turtle.u, turtle.radius));
				axes.add(currentAxis);
				break;

			case ']':
				if (!stack.isEmpty()) {
					turtle = stack.pop();
				}
				if (!axisStack.isEmpty()) {
					currentAxis = axisStack.pop();
				}
				break;

			case 'F': {
				double lenFactor = Double.isNaN(p) ? 1.0 : p;
				double jitterLen = (jitterDeg > 0.0) ? (1.0 + (rng.nextDouble() - 0.5) * 0.12) : 1.0;
				double step = baseStep * turtle.stepScale * lenFactor * jitterLen;

				if (jitterDeg > 0.0) {
					turtle.yaw((rng.nextDouble() - 0.5) * jitterDeg);
					turtle.pitch((rng.nextDouble() - 0.5) * jitterDeg);
				}

				turtle.pos = turtle.pos.add(turtle.h.scale(step));
				if (Math.abs(tropY) > 1e-9 && Math.abs(elasticity) > 1e-9) {
					turtle.applyTropism(tropismVec, elasticity * (1.0 + 0.15 * turtle.order));
				}
				if (Math.abs(radiusDecay - 1.0) > 1e-9) {
					turtle.radius = Math.max(0.0018, turtle.radius * radiusDecay);
				}

				currentAxis.nodes.add(new AxisNode(turtle.pos, turtle.h, turtle.l, turtle.u, turtle.radius));
				break;
			}

			case 'f': {
				double lenFactor = Double.isNaN(p) ? 1.0 : p;
				turtle.pos = turtle.pos.add(turtle.h.scale(baseStep * turtle.stepScale * lenFactor));
				currentAxis = new BranchAxis();
				currentAxis.nodes.add(new AxisNode(turtle.pos, turtle.h, turtle.l, turtle.u, turtle.radius));
				axes.add(currentAxis);
				break;
			}

			case '+':
				turtle.yaw((Double.isNaN(p) ? defaultYaw : p) + nextJitter(rng, jitterDeg));
				break;

			case '-':
				turtle.yaw(-(Double.isNaN(p) ? defaultYaw : p) + nextJitter(rng, jitterDeg));
				break;

			case '|':
				turtle.yaw(180.0);
				break;

			case '&':
				turtle.pitch((Double.isNaN(p) ? defaultPitch : p) + nextJitter(rng, jitterDeg));
				break;

			case '^':
				turtle.pitch(-(Double.isNaN(p) ? defaultPitch : p) + nextJitter(rng, jitterDeg));
				break;

			case '/':
				turtle.roll((Double.isNaN(p) ? defaultRoll : p) + nextJitter(rng, jitterDeg * 0.5));
				break;

			case '\\':
				turtle.roll(-(Double.isNaN(p) ? defaultRoll : p) + nextJitter(rng, jitterDeg * 0.5));
				break;

			case '$':
				turtle.rollToHorizontal();
				if (!Double.isNaN(p)) {
					turtle.stepScale *= p;
				}
				break;

			case '!': {
				double factor = Double.isNaN(p) ? 0.85 : p;
				turtle.radius = Math.max(0.0018, turtle.radius * factor);
				turtle.stepScale *= Math.pow(factor, 0.45);
				break;
			}

			case '~': {
				if (leavesEnabled) {
					double scale = Double.isNaN(p) ? 1.0 : p;
					double rScale = (jitterDeg > 0.0) ? (0.90 + rng.nextDouble() * 0.22) : 1.0;
					double lLen = baseLeafLen * Math.max(0.35, turtle.stepScale) * scale * rScale;
					double lWid = baseLeafWid * Math.max(0.35, turtle.stepScale) * scale * rScale;
					double fold = 14.0 + (jitterDeg > 0.0 ? rng.nextDouble() * 8.0 : 0.0);
					double arch = 18.0 + (jitterDeg > 0.0 ? rng.nextDouble() * 12.0 : 0.0);
					leaves.add(new LeafBlade(turtle.pos, turtle.h, turtle.l, turtle.u, lLen, lWid, fold, arch));
				}
				break;
			}

			default:
				// Symbole non terminal sans action geometrique directe
				break;
			}
		}
	}

	private static double nextJitter(Random rng, double jitterDeg) {
		return (jitterDeg > 0.0) ? (rng.nextDouble() - 0.5) * jitterDeg : 0.0;
	}

	/**
	 * Construit un mesh2 POV-Ray lisse par balayage circulaire (PlantGL
	 * Extrusion/Sweep) sur chaque axe continu, avec normales analytiques par
	 * sommet.
	 */
	private void appendSmoothSweepMesh2(StringBuilder sb, String declareName, List<BranchAxis> axes, int radialSides,
			String textureBlock) {
		List<Vec3> vertices = new ArrayList<>();
		List<Vec3> normals = new ArrayList<>();
		List<int[]> faces = new ArrayList<>();

		for (BranchAxis axis : axes) {
			int nNodes = axis.nodes.size();
			if (nNodes < 2) {
				continue;
			}
			int baseVertexOffset = vertices.size();

			for (int i = 0; i < nNodes; i++) {
				AxisNode node = axis.nodes.get(i);
				double r = (i == nNodes - 1) ? node.radius * 0.45 : node.radius;
				for (int s = 0; s < radialSides; s++) {
					double theta = (2.0 * Math.PI * s) / radialSides;
					double cosT = Math.cos(theta);
					double sinT = Math.sin(theta);
					Vec3 radialDir = node.l.scale(cosT)
						.add(node.u.scale(sinT))
						.normalize();
					Vec3 vPos = node.pos.add(radialDir.scale(r));
					vertices.add(vPos);
					normals.add(radialDir);
				}
			}

			for (int i = 0; i < nNodes - 1; i++) {
				int ring0 = baseVertexOffset + i * radialSides;
				int ring1 = baseVertexOffset + (i + 1) * radialSides;
				for (int s = 0; s < radialSides; s++) {
					int sNext = (s + 1) % radialSides;
					int a = ring0 + s;
					int b = ring0 + sNext;
					int c = ring1 + sNext;
					int d = ring1 + s;
					faces.add(new int[] { a, b, c });
					faces.add(new int[] { a, c, d });
				}
			}

			// Pointe fermee a l'extremite distale
			AxisNode tipNode = axis.nodes.get(nNodes - 1);
			Vec3 tipPos = tipNode.pos.add(tipNode.h.scale(tipNode.radius * 1.2));
			int tipIdx = vertices.size();
			vertices.add(tipPos);
			normals.add(tipNode.h.normalize());
			int lastRing = baseVertexOffset + (nNodes - 1) * radialSides;
			for (int s = 0; s < radialSides; s++) {
				int sNext = (s + 1) % radialSides;
				faces.add(new int[] { lastRing + s, lastRing + sNext, tipIdx });
			}
		}

		sb.append("#declare ")
			.append(declareName)
			.append(" = mesh2 {\n");
		appendMesh2Body(sb, vertices, normals, faces, textureBlock);
		sb.append("}\n\n");
	}

	/**
	 * Construit un mesh2 POV-Ray pour les limbes/folioles : chaque feuille est un
	 * maillage a 6 sommets et 4 triangles avec pliure centrale en V et courbure
	 * vers l'avant.
	 */
	private void appendLeavesMesh2(StringBuilder sb, String declareName, List<LeafBlade> leaves, String textureBlock) {
		List<Vec3> vertices = new ArrayList<>();
		List<Vec3> normals = new ArrayList<>();
		List<int[]> faces = new ArrayList<>();

		for (LeafBlade lf : leaves) {
			int base = vertices.size();
			Vec3 hMid = lf.h.rotateAround(lf.l, -lf.archAngleDeg * 0.35)
				.normalize();
			Vec3 hTip = lf.h.rotateAround(lf.l, -lf.archAngleDeg)
				.normalize();
			Vec3 uMid = hMid.cross(lf.l)
				.normalize();
			Vec3 uTip = hTip.cross(lf.l)
				.normalize();

			double lift = Math.sin(Math.toRadians(lf.foldAngleDeg)) * (lf.width * 0.5);
			double halfW = Math.cos(Math.toRadians(lf.foldAngleDeg)) * (lf.width * 0.5);

			Vec3 p0 = lf.origin;
			Vec3 p1 = p0.add(hMid.scale(lf.length * 0.48));
			Vec3 p2 = p1.add(lf.l.scale(halfW))
				.add(uMid.scale(lift));
			Vec3 p3 = p1.add(lf.l.scale(-halfW))
				.add(uMid.scale(lift));
			Vec3 p4 = p1.add(hTip.scale(lf.length * 0.52));

			Vec3 nBase = uMid;
			Vec3 nLeft = uMid.add(lf.l.scale(-0.25))
				.normalize();
			Vec3 nRight = uMid.add(lf.l.scale(0.25))
				.normalize();
			Vec3 nTip = uTip;

			vertices.add(p0);
			normals.add(nBase);
			vertices.add(p1);
			normals.add(nBase);
			vertices.add(p2);
			normals.add(nLeft);
			vertices.add(p3);
			normals.add(nRight);
			vertices.add(p4);
			normals.add(nTip);

			faces.add(new int[] { base + 0, base + 2, base + 1 });
			faces.add(new int[] { base + 0, base + 1, base + 3 });
			faces.add(new int[] { base + 1, base + 2, base + 4 });
			faces.add(new int[] { base + 1, base + 4, base + 3 });
		}

		sb.append("#declare ")
			.append(declareName)
			.append(" = mesh2 {\n");
		appendMesh2Body(sb, vertices, normals, faces, textureBlock);
		sb.append("}\n\n");
	}

	private static void appendMesh2Body(StringBuilder sb, List<Vec3> vertices, List<Vec3> normals, List<int[]> faces,
			String textureBlock) {
		sb.append("    vertex_vectors {\n        ")
			.append(vertices.size());
		for (Vec3 v : vertices) {
			sb.append(",\n        <")
				.append(fmt(v.x))
				.append(", ")
				.append(fmt(v.y))
				.append(", ")
				.append(fmt(v.z))
				.append(">");
		}
		sb.append("\n    }\n");

		sb.append("    normal_vectors {\n        ")
			.append(normals.size());
		for (Vec3 n : normals) {
			sb.append(",\n        <")
				.append(fmt(n.x))
				.append(", ")
				.append(fmt(n.y))
				.append(", ")
				.append(fmt(n.z))
				.append(">");
		}
		sb.append("\n    }\n");

		sb.append("    face_indices {\n        ")
			.append(faces.size());
		for (int[] f : faces) {
			sb.append(",\n        <")
				.append(f[0])
				.append(", ")
				.append(f[1])
				.append(", ")
				.append(f[2])
				.append(">");
		}
		sb.append("\n    }\n");
		sb.append("    ")
			.append(textureBlock)
			.append("\n");
	}

	private String buildPovIncludeContent() {
		Map<Character, String> rules = parseProductions();
		String axiom = axiomField.getText()
			.trim();
		int iterations = ((Number) depthSpinner.getValue()).intValue();
		OutputGeometryMode mode = (OutputGeometryMode) outputModeCombo.getSelectedItem();
		int radialSides = ((Number) radialSidesSpinner.getValue()).intValue();

		String objName = sanitizeIdent(objectNameField.getText());
		String bodyTex = sanitizeTexture(bodyTextureField.getText(),
				"pigment { color rgb <0.28, 0.20, 0.12> } finish { ambient 0.12 diffuse 0.72 }");
		String leafTex = sanitizeTexture(leafTextureField.getText(),
				"pigment { color rgb <0.16, 0.52, 0.18> } finish { ambient 0.14 diffuse 0.78 }");

		String expanded = rewriteLSystem(axiom, rules, iterations);
		List<BranchAxis> axes = new ArrayList<>();
		List<LeafBlade> leaves = new ArrayList<>();
		interpretTurtle(expanded, axes, leaves);

		int segmentCount = 0;
		for (BranchAxis ax : axes) {
			if (ax.nodes.size() > 1) {
				segmentCount += ax.nodes.size() - 1;
			}
		}

		StringBuilder sb = new StringBuilder(segmentCount * 240 + leaves.size() * 220 + 1024);
		sb.append("// Genere par le plugin jEdit POV-Ray (Moteur botanique PlantGL / L-Py)\n");
		sb.append("// Axiome: ")
			.append(axiom)
			.append(" | Iterations: ")
			.append(iterations)
			.append(" | Axes: ")
			.append(axes.size())
			.append(" | Troncons: ")
			.append(segmentCount)
			.append(" | Folioles: ")
			.append(leaves.size())
			.append("\n\n");

		String bodyName = objName + "_Corps";
		String leavesName = objName + "_Feuilles";

		if (mode == OutputGeometryMode.BLOB_BODY_MESH_LEAVES) {
			sb.append("#declare ")
				.append(bodyName)
				.append(" = blob {\n");
			sb.append("    threshold 0.62\n");
			for (BranchAxis ax : axes) {
				for (int i = 0; i < ax.nodes.size() - 1; i++) {
					AxisNode n0 = ax.nodes.get(i);
					AxisNode n1 = ax.nodes.get(i + 1);
					sb.append("    cylinder { <")
						.append(fmt(n0.pos.x))
						.append(", ")
						.append(fmt(n0.pos.y))
						.append(", ")
						.append(fmt(n0.pos.z))
						.append(">, <")
						.append(fmt(n1.pos.x))
						.append(", ")
						.append(fmt(n1.pos.y))
						.append(", ")
						.append(fmt(n1.pos.z))
						.append(">, ")
						.append(fmt(Math.max(n0.radius, n1.radius) * 1.45))
						.append(", 1.0 }\n");
				}
			}
			if (segmentCount <= 3500) {
				sb.append("    sturm\n");
			}
			sb.append("    ")
				.append(bodyTex)
				.append("\n");
			sb.append("}\n\n");
		} else if (mode == OutputGeometryMode.UNION_SEGMENTS) {
			sb.append("#declare ")
				.append(bodyName)
				.append(" = union {\n");
			for (BranchAxis ax : axes) {
				for (int i = 0; i < ax.nodes.size() - 1; i++) {
					AxisNode n0 = ax.nodes.get(i);
					AxisNode n1 = ax.nodes.get(i + 1);
					sb.append("    cone { <")
						.append(fmt(n0.pos.x))
						.append(", ")
						.append(fmt(n0.pos.y))
						.append(", ")
						.append(fmt(n0.pos.z))
						.append(">, ")
						.append(fmt(n0.radius))
						.append(", <")
						.append(fmt(n1.pos.x))
						.append(", ")
						.append(fmt(n1.pos.y))
						.append(", ")
						.append(fmt(n1.pos.z))
						.append(">, ")
						.append(fmt(n1.radius))
						.append(" }\n");
					sb.append("    sphere { <")
						.append(fmt(n1.pos.x))
						.append(", ")
						.append(fmt(n1.pos.y))
						.append(", ")
						.append(fmt(n1.pos.z))
						.append(">, ")
						.append(fmt(n1.radius))
						.append(" }\n");
				}
			}
			sb.append("    ")
				.append(bodyTex)
				.append("\n");
			sb.append("}\n\n");
		} else {
			appendSmoothSweepMesh2(sb, bodyName, axes, radialSides, bodyTex);
		}

		if (!leaves.isEmpty()) {
			appendLeavesMesh2(sb, leavesName, leaves, leafTex);
			sb.append("#declare ")
				.append(objName)
				.append(" = union {\n");
			sb.append("    object { ")
				.append(bodyName)
				.append(" }\n");
			sb.append("    object { ")
				.append(leavesName)
				.append(" }\n");
			sb.append("}\n");
		} else {
			sb.append("#declare ")
				.append(objName)
				.append(" = object { ")
				.append(bodyName)
				.append(" }\n");
		}

		statusLabel.setText(
				"OK : " + axes.size() + " axes, " + segmentCount + " troncons, " + leaves.size() + " folioles/limbes.");
		return sb.toString();
	}

	private void generatePreview() {
		try {
			String content = buildPovIncludeContent();
			if (content.length() > 45_000) {
				previewArea.setText(content.substring(0, 45_000)
						+ "\n// ... (apercu tronque pour la fluidite, fichier complet genere a l'export)\n");
			} else {
				previewArea.setText(content);
			}
			previewArea.setCaretPosition(0);
		} catch (Exception ex) {
			statusLabel.setText("Erreur : " + ex.getMessage());
			previewArea.setText("// Erreur de generation :\n// " + ex.getMessage() + "\n");
		}
	}

	private void writeIncAndInsertInclude() {
		if (view == null || view.getBuffer() == null) {
			return;
		}
		JEditBuffer buf = view.getBuffer();
		if (!buf.isEditable()) {
			return;
		}

		final String content;
		try {
			content = buildPovIncludeContent();
		} catch (Exception ex) {
			JOptionPane.showMessageDialog(this, ex.getMessage(), "Erreur L-System", JOptionPane.ERROR_MESSAGE);
			return;
		}

		String incName = incFileNameField.getText()
			.trim();
		if (incName.isEmpty()) {
			incName = "plant_nature.inc";
		}
		if (!incName.endsWith(".inc")) {
			incName += ".inc";
		}
		Path fileNameOnly = Path.of(incName)
			.getFileName();
		if (fileNameOnly != null) {
			incName = fileNameOnly.toString();
		}

		Path targetDir = null;
		if (buf instanceof org.gjt.sp.jedit.Buffer diskBuf) {
			String bufPath = diskBuf.getPath();
			if (bufPath != null && !bufPath.isBlank()) {
				Path p = Path.of(bufPath);
				targetDir = Files.isDirectory(p) ? p : p.getParent();
			}
		}
		if (targetDir == null) {
			JOptionPane.showMessageDialog(this,
					"Enregistrez d'abord le fichier .pov sur disque pour determiner le dossier du .inc.",
					"Buffer non enregistre", JOptionPane.WARNING_MESSAGE);
			return;
		}
		Path incPath = targetDir.resolve(incName);

		try {
			Files.writeString(incPath, content, StandardCharsets.UTF_8);
		} catch (IOException ioEx) {
			JOptionPane.showMessageDialog(this, "Impossible d'ecrire " + incPath + " :\n" + ioEx.getMessage(),
					"Erreur d'ecriture", JOptionPane.ERROR_MESSAGE);
			return;
		}

		String objName = sanitizeIdent(objectNameField.getText());
		String snippet = "#include \"" + incName + "\"\n" + "object { " + objName + " }\n";

		int caret = (view.getTextArea() != null) ? view.getTextArea()
			.getCaretPosition() : buf.getLength();
		buf.beginCompoundEdit();
		try {
			buf.insert(caret, snippet);
		} finally {
			buf.endCompoundEdit();
		}
		dispose();
	}

	private static String sanitizeTexture(String raw, String fallback) {
		String s = (raw == null) ? "" : raw.trim();
		return s.isEmpty() ? fallback : s;
	}

	private static String sanitizeIdent(String raw) {
		String s = (raw == null) ? ""
				: raw.trim()
					.replaceAll("[^A-Za-z0-9_]", "_")
					.replaceAll("_+", "_");
		if (s.isBlank()) {
			return "Plant_Nature";
		}
		return (Character.isLetter(s.charAt(0)) || s.charAt(0) == '_') ? s : "O_" + s;
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.4f", v);
	}
}