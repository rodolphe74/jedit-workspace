package org.rodoco.jedit.plugins.povray.texture;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableModel;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.rodoco.jedit.plugins.povray.PovrayConfig;

public final class PovTextureEditorDialog extends JDialog {

	private static final long serialVersionUID = 4287449043514710548L;
	private static final Set<String> TWO_COLOR_PATTERNS = Set.of("checker", "brick");
	private static final Set<String> THREE_COLOR_PATTERNS = Set.of("hexagon");
	private static final Set<String> NON_MAP_NORMAL_PATTERNS = Set.of("bumps", "dents", "quilted", "wrinkles");
	private static final Pattern MAP_ENTRY_PATTERN = Pattern
		.compile("\\[\\s*[-+]?(?:\\d+\\.?\\d*|\\.\\d+)\\s+([^\\]]+?)\\s*\\]");
	private static final Pattern SIMPLE_TEXTURE_REF_PATTERN = Pattern
		.compile("^\\s*texture\\s*\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}\\s*$");

	private static final Map<String, String> PATTERN_HINTS = Map
		.ofEntries(Map.entry("checker", "Motif discret 2 couleurs (pas de color_map)."), Map.entry("brick",
				"Motif brique 2 couleurs : renseignez p.ex. brick_size <0.25,0.0525,0.125> mortar 0.01 dans Spec motif."),
				Map.entry("hexagon", "Motif hexagonal 3 couleurs (pas de color_map)."),
				Map.entry("average",
						"Moyenne ponderee : utilise generalement pigment_map { [poids pigment { ... }] ... }."),
				Map.entry("density_file", "Spec motif requis : df3 \"fichier.df3\" interpolate 1"),
				Map.entry("facets", "Spec motif optionnel : coords 0.5 ou size 0.2"),
				Map.entry("fractal", "Spec motif requis : mandel 25 (ou julia <0.353,0.288>, 25) interior 1, 1"),
				Map.entry("function", "Spec motif requis : { x*x + y*y }"),
				Map.entry("function_image", "Spec motif requis : 256, 256 { sin(x*10)*cos(y*10) }"),
				Map.entry("image_pattern", "Spec motif requis : png \"masque.png\" map_type 0 interpolate 2"),
				Map.entry("object", "Spec motif requis : { MonObjet } suivi de 2 couleurs ou d'un map."),
				Map.entry("pigment", "Spec motif requis : { bozo color_map { ... } }"),
				Map.entry("quilted", "Spec motif optionnel : control0 1.0 control1 1.0"),
				Map.entry("slope", "Spec motif requis : { <0, 1, 0> } (direction de pente)"),
				Map.entry("spiral1", "Spec motif requis : 4 (nombre de bras)"),
				Map.entry("spiral2", "Spec motif requis : 4 (nombre de bras)"));

	private static final Map<String, String> WARP_PRESETS = Map.of("black_hole", "<0,0,0>, 0.5 strength 1.0 falloff 2",
			"repeat", "2*x offset z*0.05 flip <0,0,0>", "turbulence", "0.5 octaves 6 lambda 2.0 omega 0.5", "scale",
			"<1,1,1>", "rotate", "<0,45,0>", "translate", "<0,0,0>");

	private static final List<String> DEFAULT_INCLUDE_FILES = List.of("textures.inc", "metals.inc", "golds.inc",
			"stones.inc", "woods.inc", "glass.inc");

	private static final Pattern DECLARE_PATTERN = Pattern
		.compile("#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(texture|pigment)\\s*\\{", Pattern.MULTILINE);

	private record IncludeTextureEntry(String name, String includeFile, String kind) {
		@Override
		public String toString() {
			return name + " [" + includeFile + "]";
		}
	}

	private static final class ActiveSlotRow {
		final String meshKey;
		final String meshLabel;
		final PovrayIncludeLibrary.Mesh2TextureInfo info;
		final int slotIndex;
		final int faceCount;
		final String originalTexture;
		final boolean isSimpleIdentifier;
		String currentTexture;

		ActiveSlotRow(String meshKey, String meshLabel, PovrayIncludeLibrary.Mesh2TextureInfo info, int slotIndex,
				int faceCount, String originalTexture, boolean isSimpleIdentifier) {
			this.meshKey = meshKey;
			this.meshLabel = meshLabel;
			this.info = info;
			this.slotIndex = slotIndex;
			this.faceCount = faceCount;
			this.originalTexture = originalTexture;
			this.isSimpleIdentifier = isSimpleIdentifier;
			this.currentTexture = originalTexture;
		}

		boolean isModified() {
			if (currentTexture == null || currentTexture.isBlank()) {
				return false;
			}
			if (!isSimpleIdentifier) {
				return !Objects.equals(originalTexture, currentTexture);
			}
			return !Objects.equals(originalTexture, currentTexture);
		}
	}

	private static final class PreviewPanel extends JPanel {
		private static final long serialVersionUID = -8301103513925364731L;
		private Image image;
		private String statusText = "Aucun rendu";

		void setImage(Image img) {
			this.image = img;
			repaint();
		}

		void setStatusText(String text) {
			this.statusText = text;
			repaint();
		}

		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

			int w = getWidth();
			int h = getHeight();
			if (image == null) {
				g2.setColor(Color.LIGHT_GRAY);
				FontMetrics fm = g2.getFontMetrics();
				int tx = (w - fm.stringWidth(statusText)) / 2;
				int ty = (h + fm.getAscent() - fm.getDescent()) / 2;
				g2.drawString(statusText, Math.max(8, tx), Math.max(16, ty));
				g2.dispose();
				return;
			}

			int side = Math.min(w, h);
			int x = (w - side) / 2;
			int y = (h - side) / 2;
			g2.drawImage(image, x, y, side, side, this);
			g2.dispose();
		}
	}

	private static final String[] POV37_PATTERNS = { "checker", "brick", "hexagon", "agate", "average", "boxed", "bozo",
			"bumps", "cells", "crackle", "cylindrical", "density_file", "dents", "facets", "fractal", "function",
			"function_image", "gradient x", "gradient y", "gradient z", "granite", "image_pattern", "leopard", "mandel",
			"marble", "object", "onion", "pigment", "planar", "quilted", "radial", "ripples", "slope", "spherical",
			"spiral1", "spiral2", "spotted", "waves", "wood", "wrinkles" };

	private final View view;
	private final File bufferFile;
	private final List<String> includesToInject;

	// En-tete
	private final JTextField nameField = new JTextField("Tex_Custom", 18);
	private final DefaultComboBoxModel<IncludeTextureEntry> includeTexturesModel = new DefaultComboBoxModel<>();
	private final JComboBox<IncludeTextureEntry> includeTexturesCombo = new JComboBox<>(includeTexturesModel);
	private final JButton rescanIncludesBtn = new JButton("Scanner .inc");
	private final Map<String, IncludeTextureEntry> includeTexturesByName = new LinkedHashMap<>();
	private final JCheckBox rawOverrideCheck = new JCheckBox("Edition manuelle du bloc POV");

	// Onglet Pigment
	private final JComboBox<String> pigmentModeCombo = new JComboBox<>(
			new String[] { "COLOR_RGB", "COLOR_RGBT", "COLOR_RGBF", "PATTERN_MAP", "IMAGE_MAP", "INCLUDE_REF" });

	// Couleur 1
	private final JButton colorPickerBtn = new JButton("Couleur 1");
	private final JSpinner rSpinner = new JSpinner(new SpinnerNumberModel(0.75, 0.0, 1.0, 0.05));
	private final JSpinner gSpinner = new JSpinner(new SpinnerNumberModel(0.75, 0.0, 1.0, 0.05));
	private final JSpinner bSpinner = new JSpinner(new SpinnerNumberModel(0.75, 0.0, 1.0, 0.05));
	private final JSpinner alphaSpinner = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 1.0, 0.05));

	// Couleur 2
	private final JButton color2PickerBtn = new JButton("Couleur 2");
	private final JSpinner r2Spinner = new JSpinner(new SpinnerNumberModel(0.88, 0.0, 1.0, 0.05));
	private final JSpinner g2Spinner = new JSpinner(new SpinnerNumberModel(0.88, 0.0, 1.0, 0.05));
	private final JSpinner b2Spinner = new JSpinner(new SpinnerNumberModel(0.90, 0.0, 1.0, 0.05));

	// Couleur 3
	private final JButton color3PickerBtn = new JButton("Couleur 3");
	private final JSpinner r3Spinner = new JSpinner(new SpinnerNumberModel(0.25, 0.0, 1.0, 0.05));
	private final JSpinner g3Spinner = new JSpinner(new SpinnerNumberModel(0.45, 0.0, 1.0, 0.05));
	private final JSpinner b3Spinner = new JSpinner(new SpinnerNumberModel(0.70, 0.0, 1.0, 0.05));

	private final JButton addColorMapEntryBtn = new JButton("+");

	private final JComboBox<String> patternCombo = new JComboBox<>(POV37_PATTERNS);
	private final JLabel patternHintLabel = new JLabel(" ");
	private final JTextField patternExtraField = new JTextField("", 30);
	private final JSpinner agateTurbSpinner = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 10.0, 0.1));
	private final JCheckBox agateTurbEnabledCheck = new JCheckBox("agate_turb", false);
	private final JComboBox<String> mapKindCombo = new JComboBox<>(new String[] { "color_map", "pigment_map" });
	private final JTextField colorMapField = new JTextField(
			"[0.0 color rgb <1.0,0.0,0.0>] [1.0 color rgb <0.0,0.0,1.0>]", 34);
	private final JComboBox<String> imageTypeCombo = new JComboBox<>(
			new String[] { "png", "jpeg", "tga", "gif", "tiff", "iff", "ppm", "pgm", "sys" });
	private final JComboBox<String> mapTypeCombo = new JComboBox<>(
			new String[] { "1 - Spherique (sphere)", "0 - Planaire", "2 - Cylindrique", "5 - Toroidal" });
	private final JComboBox<String> imageAlphaModeCombo = new JComboBox<>(
			new String[] { "Aucun", "transmit all", "filter all" });
	private final JTextField imagePathField = new JTextField("", 26);
	private final JCheckBox uvMappingCheck = new JCheckBox("uv_mapping", false);
	private final JCheckBox onceCheck = new JCheckBox("once", false);
	private final JSpinner interpolateSpinner = new JSpinner(new SpinnerNumberModel(2, 0, 4, 1));
	private final JTextField pigmentTransField = new JTextField("", 30);

	// Modificateurs de motif
	private final JSpinner frequencySpinner = new JSpinner(new SpinnerNumberModel(1.0, -100.0, 100.0, 0.25));
	private final JCheckBox frequencyEnabledCheck = new JCheckBox("frequency", false);
	private final JSpinner phaseSpinner = new JSpinner(new SpinnerNumberModel(0.0, -100.0, 100.0, 0.05));
	private final JCheckBox phaseEnabledCheck = new JCheckBox("phase", false);
	private final JComboBox<String> waveFormCombo = new JComboBox<>(new String[] { "<defaut>", "ramp_wave",
			"triangle_wave", "sine_wave", "scallop_wave", "cubic_wave", "poly_wave" });
	private final JSpinner polyWaveSpinner = new JSpinner(new SpinnerNumberModel(1.0, 0.05, 20.0, 0.1));

	private final JCheckBox turbEnabledCheck = new JCheckBox("turbulence", false);
	private final JTextField turbAmountField = new JTextField("0.5", 12);
	private final JSpinner turbOctavesSpinner = new JSpinner(new SpinnerNumberModel(6, 1, 10, 1));
	private final JSpinner turbLambdaSpinner = new JSpinner(new SpinnerNumberModel(2.0, 0.1, 10.0, 0.1));
	private final JSpinner turbOmegaSpinner = new JSpinner(new SpinnerNumberModel(0.5, 0.01, 5.0, 0.05));

	// Chaine ordonnee de warps & transformations
	private final DefaultListModel<String> warpPipelineModel = new DefaultListModel<>();
	private final JList<String> warpPipelineList = new JList<>(warpPipelineModel);
	private final JComboBox<String> warpTypeCombo = new JComboBox<>(
			new String[] { "black_hole", "repeat", "turbulence", "scale", "rotate", "translate" });
	private final JTextField warpParamsField = new JTextField(WARP_PRESETS.get("black_hole"), 28);
	private String lastAppliedWarpPreset = WARP_PRESETS.get("black_hole");
	private final JLabel warpModeHint = new JLabel();
	private final JButton switchToPatternBtn = new JButton("Activer PATTERN_MAP");
	private final JButton warpUpBtn = new JButton("Monter");
	private final JButton warpDownBtn = new JButton("Descendre");
	private final JButton warpDelBtn = new JButton("Supprimer");

	// Onglet Normal
	private final JCheckBox normalEnabledCheck = new JCheckBox("Activer normal { ... }", false);
	private final JComboBox<String> normalPatternCombo = new JComboBox<>(new String[] { "bumps", "granite", "wrinkles",
			"agate", "ripples", "waves", "dents", "leopard", "cells", "facets", "slope" });
	private final JSpinner bumpSizeSpinner = new JSpinner(new SpinnerNumberModel(0.25, -5.0, 5.0, 0.05));
	private final JSpinner normalAccuracySpinner = new JSpinner(new SpinnerNumberModel(0.02, 0.0001, 1.0, 0.01));
	private final JTextField normalMapField = new JTextField("", 34);
	private final JTextField normalTransField = new JTextField("", 30);

	// Onglet Finish
	private final JSpinner ambientSpinner = new JSpinner(new SpinnerNumberModel(0.05, 0.0, 2.0, 0.05));
	private final JSpinner emissionSpinner = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 5.0, 0.05));
	private final JSpinner diffuseSpinner = new JSpinner(new SpinnerNumberModel(0.7, 0.0, 2.0, 0.05));
	private final JSpinner brillianceSpinner = new JSpinner(new SpinnerNumberModel(1.0, 0.1, 20.0, 0.1));
	private final JCheckBox usePhongCheck = new JCheckBox("Utiliser phong / phong_size (sinon specular / roughness)",
			false);
	private final JSpinner highlightSpinner = new JSpinner(new SpinnerNumberModel(0.25, 0.0, 2.0, 0.05));
	private final JSpinner highlightSizeSpinner = new JSpinner(new SpinnerNumberModel(0.05, 0.0005, 2.0, 0.01));
	private final JCheckBox reflectionEnabledCheck = new JCheckBox("Activer reflection { ... }", false);
	private final JSpinner reflMinSpinner = new JSpinner(new SpinnerNumberModel(0.05, 0.0, 1.0, 0.05));
	private final JSpinner reflMaxSpinner = new JSpinner(new SpinnerNumberModel(0.35, 0.0, 1.0, 0.05));
	private final JSpinner reflExponentSpinner = new JSpinner(new SpinnerNumberModel(1.0, 0.1, 5.0, 0.1));
	private final JCheckBox metallicCheck = new JCheckBox("metallic", false);
	private final JCheckBox fresnelCheck = new JCheckBox("fresnel (POV 3.7+)", false);
	private final JCheckBox iridEnabledCheck = new JCheckBox("Activer irid { ... }", false);
	private final JSpinner iridAmountSpinner = new JSpinner(new SpinnerNumberModel(0.25, 0.0, 1.0, 0.05));
	private final JSpinner iridThicknessSpinner = new JSpinner(new SpinnerNumberModel(0.5, 0.0, 5.0, 0.1));

	// Transformations globales de la texture
	private final JTextField texScaleField = new JTextField("", 14);
	private final JTextField texRotateField = new JTextField("", 14);
	private final JTextField texTranslateField = new JTextField("", 14);

	// Code et rendu
	private final JTextArea povCodeArea = new JTextArea(16, 48);
	private final JTextArea logArea = new JTextArea(6, 34);
	private final PreviewPanel previewPanel = new PreviewPanel();
	private final JSpinner renderWidthSpinner = new JSpinner(new SpinnerNumberModel(512, 64, 1024, 16));
	private final JSpinner renderHeightSpinner = new JSpinner(new SpinnerNumberModel(512, 64, 1024, 16));
	private final JCheckBox aaCheck = new JCheckBox("Anti-aliasing (+A0.3)", true);
	private final JButton renderBtn = new JButton("Rendu 4 objets");
	private final JButton patchTextureListBtn = new JButton("Patcher texture_list...");
	private final JButton insertBtn = new JButton("Inserer dans le buffer");

	private boolean syncingUi = false;

	public PovTextureEditorDialog(Frame owner, View view, List<String> includesToInject) {
		super(owner, "Editeur de texture POV-Ray 3.7", true);
		this.view = view;
		this.includesToInject = includesToInject != null ? List.copyOf(includesToInject) : List.of();
		this.bufferFile = (view != null && view.getBuffer() != null && view.getBuffer()
			.getPath() != null) ? new File(view.getBuffer()
				.getPath()) : null;

		buildUi();
		wireEvents();
		scanIncludeTextures();
		updatePigmentControlsState();
		updateNormalControlsState();
		updateFinishControlsState();
		rebuildPovCodeFromForm();

		pack();
		setMinimumSize(new Dimension(1120, 760));
		setLocationRelativeTo(owner);
	}

	private void buildUi() {
		setLayout(new BorderLayout(8, 8));
		((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		topBar.add(new JLabel("Nom (#declare) :"));
		topBar.add(nameField);
		topBar.add(new JLabel("Includes :"));
		includeTexturesCombo.setPreferredSize(new Dimension(250, 26));
		topBar.add(includeTexturesCombo);
		topBar.add(rescanIncludesBtn);
		topBar.add(rawOverrideCheck);
		add(topBar, BorderLayout.NORTH);

		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("Pigment", buildPigmentTab());
		tabs.addTab("Warps & Modifs", buildWarpsAndModifiersTab());
		tabs.addTab("Normal", buildNormalTab());
		tabs.addTab("Finish", buildFinishTab());
		tabs.addTab("Transformations", buildTransformsTab());

		Font mono = new Font(Font.MONOSPACED, Font.PLAIN, 12);
		povCodeArea.setFont(mono);
		povCodeArea.setTabSize(4);

		JPanel codePanel = new JPanel(new BorderLayout(4, 4));
		codePanel.setBorder(BorderFactory.createTitledBorder("Declaration POV-Ray generee"));
		codePanel.add(new JScrollPane(povCodeArea), BorderLayout.CENTER);

		JSplitPane leftSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tabs, codePanel);
		leftSplit.setResizeWeight(0.58);

		JPanel rightPanel = new JPanel(new BorderLayout(6, 6));
		rightPanel.setBorder(BorderFactory.createTitledBorder("Apercu 1:1 (cube, sphere, tore, cone)"));

		JPanel renderOpts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
		renderOpts.add(new JLabel("L:"));
		renderOpts.add(renderWidthSpinner);
		renderOpts.add(new JLabel("H:"));
		renderOpts.add(renderHeightSpinner);
		renderOpts.add(aaCheck);
		renderOpts.add(renderBtn);

		previewPanel.setPreferredSize(new Dimension(360, 360));
		previewPanel.setOpaque(true);
		previewPanel.setBackground(new Color(42, 46, 52));

		logArea.setEditable(false);
		logArea.setFont(mono);

		JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, previewPanel, new JScrollPane(logArea));
		rightSplit.setResizeWeight(0.78);

		rightPanel.add(renderOpts, BorderLayout.NORTH);
		rightPanel.add(rightSplit, BorderLayout.CENTER);

		JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftSplit, rightPanel);
		mainSplit.setResizeWeight(0.60);
		add(mainSplit, BorderLayout.CENTER);

		JPanel bottomBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
		JButton closeBtn = new JButton("Fermer");
		closeBtn.addActionListener(e -> dispose());
		patchTextureListBtn.addActionListener(e -> openTextureListPatchDialog());
		bottomBar.add(patchTextureListBtn);
		bottomBar.add(insertBtn);
		bottomBar.add(closeBtn);
		add(bottomBar, BorderLayout.SOUTH);
	}

	private JPanel buildPigmentTab() {
		JPanel p = new JPanel(new GridBagLayout());
		GridBagConstraints gbc = baseGbc();
		int row = 0;

		addRow(p, gbc, row++, "Type de pigment :", pigmentModeCombo);

		JPanel rgbPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		rgbPanel.add(colorPickerBtn);
		rgbPanel.add(new JLabel("R"));
		rgbPanel.add(rSpinner);
		rgbPanel.add(new JLabel("G"));
		rgbPanel.add(gSpinner);
		rgbPanel.add(new JLabel("B"));
		rgbPanel.add(bSpinner);
		rgbPanel.add(new JLabel("T/F"));
		rgbPanel.add(alphaSpinner);
		addRow(p, gbc, row++, "Couleur 1 :", rgbPanel);

		JPanel rgb2Panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		rgb2Panel.add(color2PickerBtn);
		rgb2Panel.add(new JLabel("R"));
		rgb2Panel.add(r2Spinner);
		rgb2Panel.add(new JLabel("G"));
		rgb2Panel.add(g2Spinner);
		rgb2Panel.add(new JLabel("B"));
		rgb2Panel.add(b2Spinner);
		addRow(p, gbc, row++, "Couleur 2 (tuile/mortier) :", rgb2Panel);

		JPanel rgb3Panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		rgb3Panel.add(color3PickerBtn);
		rgb3Panel.add(new JLabel("R"));
		rgb3Panel.add(r3Spinner);
		rgb3Panel.add(new JLabel("G"));
		rgb3Panel.add(g3Spinner);
		rgb3Panel.add(new JLabel("B"));
		rgb3Panel.add(b3Spinner);
		addRow(p, gbc, row++, "Couleur 3 (hexagon) :", rgb3Panel);

		JPanel patternTopPanel = new JPanel(new BorderLayout(8, 0));
		patternTopPanel.add(patternCombo, BorderLayout.WEST);
		patternHintLabel.setFont(patternHintLabel.getFont()
			.deriveFont(Font.ITALIC, 11f));
		patternTopPanel.add(patternHintLabel, BorderLayout.CENTER);
		addRow(p, gbc, row++, "Motif (3.7) :", patternTopPanel);

		JPanel agatePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		agatePanel.add(agateTurbEnabledCheck);
		agatePanel.add(agateTurbSpinner);
		agatePanel.add(new JLabel("Spec motif :"));
		agatePanel.add(patternExtraField);
		addRow(p, gbc, row++, "Options motif :", agatePanel);

		JPanel mapPanel = new JPanel(new BorderLayout(6, 0));
		mapPanel.add(mapKindCombo, BorderLayout.WEST);
		mapPanel.add(colorMapField, BorderLayout.CENTER);
		addColorMapEntryBtn.setToolTipText("Ajouter une entree color_map via le selecteur de couleur");
		addColorMapEntryBtn.setMargin(new Insets(2, 8, 2, 8));
		mapPanel.add(addColorMapEntryBtn, BorderLayout.EAST);
		addRow(p, gbc, row++, "Carte (map) :", mapPanel);

		JPanel imgPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		JButton browseBtn = new JButton("Parcourir...");
		browseBtn.addActionListener(e -> chooseImageFile());
		imgPanel.add(imageTypeCombo);
		imgPanel.add(imagePathField);
		imgPanel.add(browseBtn);
		addRow(p, gbc, row++, "image_map :", imgPanel);

		JPanel imgOpts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		imgOpts.add(new JLabel("map_type"));
		imgOpts.add(mapTypeCombo);
		imgOpts.add(uvMappingCheck);
		imgOpts.add(onceCheck);
		imgOpts.add(new JLabel("interp."));
		imgOpts.add(interpolateSpinner);
		addRow(p, gbc, row++, "Options image :", imgOpts);

		JPanel imgAlphaPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		imgAlphaPanel.add(imageAlphaModeCombo);
		imgAlphaPanel.add(alphaSpinner);
		addRow(p, gbc, row++, "Transparence img :", imgAlphaPanel);

		addRow(p, gbc, row++, "Transfos pigment :", pigmentTransField);
		return p;
	}

	private JPanel buildWarpsAndModifiersTab() {
		JPanel p = new JPanel(new GridBagLayout());
		GridBagConstraints gbc = baseGbc();
		int row = 0;

		JPanel modeBanner = new JPanel(new BorderLayout(8, 0));
		modeBanner.add(warpModeHint, BorderLayout.CENTER);
		switchToPatternBtn.addActionListener(e -> {
			pigmentModeCombo.setSelectedItem("PATTERN_MAP");
			if (patternCombo.getSelectedItem() == null || "checker".equals(patternCombo.getSelectedItem())) {
				patternCombo.setSelectedItem("bozo");
			}
			updatePigmentControlsState();
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		});
		modeBanner.add(switchToPatternBtn, BorderLayout.EAST);
		gbc.gridy = row++;
		gbc.gridx = 0;
		gbc.gridwidth = 2;
		p.add(modeBanner, gbc);
		gbc.gridwidth = 1;

		JPanel freqPhasePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		freqPhasePanel.add(frequencyEnabledCheck);
		freqPhasePanel.add(frequencySpinner);
		freqPhasePanel.add(phaseEnabledCheck);
		freqPhasePanel.add(phaseSpinner);
		addRow(p, gbc, row++, "Freq / Phase :", freqPhasePanel);

		JPanel wavePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		wavePanel.add(waveFormCombo);
		wavePanel.add(new JLabel("poly_wave exp :"));
		wavePanel.add(polyWaveSpinner);
		addRow(p, gbc, row++, "Waveform :", wavePanel);

		JPanel turbPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		turbPanel.add(turbEnabledCheck);
		turbPanel.add(turbAmountField);
		turbPanel.add(new JLabel("octaves"));
		turbPanel.add(turbOctavesSpinner);
		turbPanel.add(new JLabel("lambda"));
		turbPanel.add(turbLambdaSpinner);
		turbPanel.add(new JLabel("omega"));
		turbPanel.add(turbOmegaSpinner);
		addRow(p, gbc, row++, "Turbulence :", turbPanel);

		JPanel addWarpPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		JButton addBtn = new JButton("Ajouter");

		addBtn.addActionListener(e -> {
			String type = (String) warpTypeCombo.getSelectedItem();
			String params = normalizeWarpParams(type, warpParamsField.getText());
			if (params.isEmpty()) {
				return;
			}
			String entry = switch (type) {
			case "black_hole", "repeat", "turbulence" -> "warp { " + type + " " + params + " }";
			default -> type + " " + params;
			};
			warpPipelineModel.addElement(entry);

			if (!"PATTERN_MAP".equals(pigmentModeCombo.getSelectedItem())) {
				syncingUi = true;
				pigmentModeCombo.setSelectedItem("PATTERN_MAP");
				if (patternCombo.getSelectedItem() == null) {
					patternCombo.setSelectedItem("bozo");
				}
				syncingUi = false;
			}
			updatePigmentControlsState();
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		});
		warpUpBtn.addActionListener(e -> moveSelectedWarp(-1));
		warpDownBtn.addActionListener(e -> moveSelectedWarp(1));
		warpDelBtn.addActionListener(e -> {
			int idx = warpPipelineList.getSelectedIndex();
			if (idx >= 0) {
				warpPipelineModel.remove(idx);
				updatePigmentControlsState();
				if (!rawOverrideCheck.isSelected()) {
					rebuildPovCodeFromForm();
				}
			}
		});

		addWarpPanel.add(warpTypeCombo);
		addWarpPanel.add(warpParamsField);
		addWarpPanel.add(addBtn);
		addRow(p, gbc, row++, "Etape ordonnee :", addWarpPanel);

		JPanel listPanel = new JPanel(new BorderLayout(4, 4));
		listPanel.add(new JScrollPane(warpPipelineList), BorderLayout.CENTER);
		JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		btns.add(warpUpBtn);
		btns.add(warpDownBtn);
		btns.add(warpDelBtn);
		listPanel.add(btns, BorderLayout.SOUTH);

		gbc.gridy = row;
		gbc.gridx = 0;
		gbc.gridwidth = 2;
		gbc.weighty = 1.0;
		gbc.fill = GridBagConstraints.BOTH;
		p.add(listPanel, gbc);
		gbc.gridwidth = 1;
		gbc.weighty = 0.0;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		return p;
	}

	private static String normalizeWarpParams(String type, String raw) {
		if (raw == null) {
			return "";
		}
		String trimmed = raw.trim();
		if (trimmed.isEmpty()) {
			return "";
		}
		if ("turbulence".equals(type)) {
			String cleaned = trimmed.replaceAll("^<[^>]+>\\s*,\\s*", "")
				.replaceAll("\\b(strength|falloff)\\s+[-+]?[0-9]*\\.?[0-9]+", "")
				.replaceAll("\\binverse\\b", "")
				.replaceAll("\\s+", " ")
				.trim();
			return cleaned.isEmpty() ? "0.5" : cleaned;
		}
		return trimmed;
	}

	private void moveSelectedWarp(int delta) {
		int idx = warpPipelineList.getSelectedIndex();
		int target = idx + delta;
		if (idx >= 0 && target >= 0 && target < warpPipelineModel.size()) {
			String item = warpPipelineModel.remove(idx);
			warpPipelineModel.add(target, item);
			warpPipelineList.setSelectedIndex(target);
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		}
	}

	private JPanel buildNormalTab() {
		JPanel p = new JPanel(new GridBagLayout());
		GridBagConstraints gbc = baseGbc();
		int row = 0;

		addRow(p, gbc, row++, "", normalEnabledCheck);
		addRow(p, gbc, row++, "Motif normal :", normalPatternCombo);

		JPanel sizePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		sizePanel.add(new JLabel("bump_size"));
		sizePanel.add(bumpSizeSpinner);
		sizePanel.add(new JLabel("accuracy"));
		sizePanel.add(normalAccuracySpinner);
		addRow(p, gbc, row++, "Intensite :", sizePanel);

		addRow(p, gbc, row++, "normal_map :", normalMapField);
		addRow(p, gbc, row++, "Transfos normal :", normalTransField);
		return p;
	}

	private JPanel buildFinishTab() {
		JPanel p = new JPanel(new GridBagLayout());
		GridBagConstraints gbc = baseGbc();
		int row = 0;

		JPanel lumPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		lumPanel.add(new JLabel("ambient"));
		lumPanel.add(ambientSpinner);
		lumPanel.add(new JLabel("emission"));
		lumPanel.add(emissionSpinner);
		lumPanel.add(new JLabel("diffuse"));
		lumPanel.add(diffuseSpinner);
		lumPanel.add(new JLabel("brilliance"));
		lumPanel.add(brillianceSpinner);
		addRow(p, gbc, row++, "Eclairage :", lumPanel);

		addRow(p, gbc, row++, "", usePhongCheck);

		JPanel hiPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		hiPanel.add(new JLabel("intensite"));
		hiPanel.add(highlightSpinner);
		hiPanel.add(new JLabel("taille/rugosite"));
		hiPanel.add(highlightSizeSpinner);
		addRow(p, gbc, row++, "Reflet direct :", hiPanel);

		addRow(p, gbc, row++, "", reflectionEnabledCheck);

		JPanel reflPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		reflPanel.add(new JLabel("min"));
		reflPanel.add(reflMinSpinner);
		reflPanel.add(new JLabel("max"));
		reflPanel.add(reflMaxSpinner);
		reflPanel.add(new JLabel("exponent"));
		reflPanel.add(reflExponentSpinner);
		reflPanel.add(metallicCheck);
		reflPanel.add(fresnelCheck);
		addRow(p, gbc, row++, "Reflection :", reflPanel);

		addRow(p, gbc, row++, "", iridEnabledCheck);

		JPanel iridPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		iridPanel.add(new JLabel("amount"));
		iridPanel.add(iridAmountSpinner);
		iridPanel.add(new JLabel("thickness"));
		iridPanel.add(iridThicknessSpinner);
		addRow(p, gbc, row++, "Iridescence :", iridPanel);

		return p;
	}

	private JPanel buildTransformsTab() {
		JPanel p = new JPanel(new GridBagLayout());
		GridBagConstraints gbc = baseGbc();
		int row = 0;

		addRow(p, gbc, row++, "scale (ex: 0.5 ou <1,2,1>) :", texScaleField);
		addRow(p, gbc, row++, "rotate (ex: <0,45,0>) :", texRotateField);
		addRow(p, gbc, row++, "translate (ex: <0,0.5,0>) :", texTranslateField);
		return p;
	}

	private GridBagConstraints baseGbc() {
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(4, 6, 4, 6);
		gbc.anchor = GridBagConstraints.WEST;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		return gbc;
	}

	private void addRow(JPanel panel, GridBagConstraints gbc, int row, String label, JComponent comp) {
		gbc.gridy = row;
		gbc.gridx = 0;
		gbc.weightx = 0.0;
		panel.add(new JLabel(label), gbc);

		gbc.gridx = 1;
		gbc.weightx = 1.0;
		panel.add(comp, gbc);
	}

	private void wireColorPicker(JButton btn, String title, JSpinner rSp, JSpinner gSp, JSpinner bSp,
			Runnable onFormChange) {
		btn.addActionListener(e -> {
			Color initial = new Color(clampByte(d(rSp)), clampByte(d(gSp)), clampByte(d(bSp)));
			Color chosen = JColorChooser.showDialog(this, title, initial);
			if (chosen != null) {
				syncingUi = true;
				rSp.setValue(chosen.getRed() / 255.0);
				gSp.setValue(chosen.getGreen() / 255.0);
				bSp.setValue(chosen.getBlue() / 255.0);
				syncingUi = false;
				onFormChange.run();
			}
		});
	}

	private void wireEvents() {
		Runnable onFormChange = () -> {
			updatePigmentControlsState();
			updateNormalControlsState();
			updateFinishControlsState();
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		};

		rescanIncludesBtn.addActionListener(e -> {
			scanIncludeTextures();
			updatePigmentControlsState();
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		});

		includeTexturesCombo.addActionListener(e -> {
			if (syncingUi) {
				return;
			}
			IncludeTextureEntry entry = (IncludeTextureEntry) includeTexturesCombo.getSelectedItem();
			if (entry == null) {
				return;
			}
			includeTexturesCombo.setToolTipText(entry.kind() + " (" + entry.includeFile() + ")");
			syncingUi = true;
			nameField.setText(entry.name());
			if ("texture".equals(entry.kind())) {
				pigmentModeCombo.setSelectedItem("INCLUDE_REF");
			} else if ("pigment".equals(entry.kind())) {
				pigmentModeCombo.setSelectedItem("PATTERN_MAP");
			}
			syncingUi = false;
			onFormChange.run();
		});

		rawOverrideCheck.addActionListener(e -> {
			povCodeArea.setEditable(rawOverrideCheck.isSelected());
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		});

		patternCombo.addActionListener(e -> {
			if (syncingUi) {
				return;
			}
			String pat = (String) patternCombo.getSelectedItem();
			if ("average".equals(pat)) {
				syncingUi = true;
				mapKindCombo.setSelectedItem("pigment_map");
				if (colorMapField.getText()
					.trim()
					.startsWith("[0.0 color rgb")) {
					colorMapField.setText("[1.0 pigment { bozo }] [1.0 pigment { granite }]");
				}
				syncingUi = false;
			}
			onFormChange.run();
		});

		warpTypeCombo.addActionListener(e -> {
			if (syncingUi) {
				return;
			}
			String type = (String) warpTypeCombo.getSelectedItem();
			String preset = WARP_PRESETS.get(type);
			String current = warpParamsField.getText()
				.trim();
			if (preset != null && (current.isEmpty() || current.equals(lastAppliedWarpPreset))) {
				syncingUi = true;
				warpParamsField.setText(preset);
				lastAppliedWarpPreset = preset;
				syncingUi = false;
			}
			onFormChange.run();
		});

		wireColorPicker(colorPickerBtn, "Couleur 1 du pigment", rSpinner, gSpinner, bSpinner, onFormChange);
		wireColorPicker(color2PickerBtn, "Couleur 2 (tuile / mortier)", r2Spinner, g2Spinner, b2Spinner, onFormChange);
		wireColorPicker(color3PickerBtn, "Couleur 3 (hexagon)", r3Spinner, g3Spinner, b3Spinner, onFormChange);
		addColorMapEntryBtn.addActionListener(e -> appendColorToColorMap());

		DocumentListener docListener = new DocumentListener() {
			@Override
			public void insertUpdate(DocumentEvent e) {
				if (!syncingUi)
					onFormChange.run();
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				if (!syncingUi)
					onFormChange.run();
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				if (!syncingUi)
					onFormChange.run();
			}
		};

		for (JTextField tf : List.of(nameField, patternExtraField, colorMapField, imagePathField, pigmentTransField,
				normalMapField, normalTransField, turbAmountField, warpParamsField, texScaleField, texRotateField,
				texTranslateField)) {
			tf.getDocument()
				.addDocumentListener(docListener);
		}

		for (JComboBox<?> cb : List.of(pigmentModeCombo, mapKindCombo, imageTypeCombo, mapTypeCombo,
				imageAlphaModeCombo, waveFormCombo, normalPatternCombo)) {
			cb.addActionListener(e -> {
				if (!syncingUi)
					onFormChange.run();
			});
		}

		for (JCheckBox chk : List.of(uvMappingCheck, onceCheck, agateTurbEnabledCheck, frequencyEnabledCheck,
				phaseEnabledCheck, turbEnabledCheck, normalEnabledCheck, usePhongCheck, reflectionEnabledCheck,
				metallicCheck, fresnelCheck, iridEnabledCheck)) {
			chk.addActionListener(e -> {
				if (!syncingUi)
					onFormChange.run();
			});
		}

		for (JSpinner sp : List.of(rSpinner, gSpinner, bSpinner, alphaSpinner, r2Spinner, g2Spinner, b2Spinner,
				r3Spinner, g3Spinner, b3Spinner, agateTurbSpinner, interpolateSpinner, frequencySpinner, phaseSpinner,
				polyWaveSpinner, turbOctavesSpinner, turbLambdaSpinner, turbOmegaSpinner, bumpSizeSpinner,
				normalAccuracySpinner, ambientSpinner, emissionSpinner, diffuseSpinner, brillianceSpinner,
				highlightSpinner, highlightSizeSpinner, reflMinSpinner, reflMaxSpinner, reflExponentSpinner,
				iridAmountSpinner, iridThicknessSpinner)) {
			sp.addChangeListener(e -> {
				if (!syncingUi)
					onFormChange.run();
			});
		}

		renderWidthSpinner.addChangeListener(e -> {
			if (syncingUi) {
				return;
			}
			syncingUi = true;
			renderHeightSpinner.setValue(renderWidthSpinner.getValue());
			syncingUi = false;
		});

		renderHeightSpinner.addChangeListener(e -> {
			if (syncingUi) {
				return;
			}
			syncingUi = true;
			renderWidthSpinner.setValue(renderHeightSpinner.getValue());
			syncingUi = false;
		});

		renderBtn.addActionListener(e -> startSphereRender());
		insertBtn.addActionListener(e -> insertIntoBuffer());
	}

	private void appendColorToColorMap() {
		if (!"color_map".equals(mapKindCombo.getSelectedItem())) {
			syncingUi = true;
			mapKindCombo.setSelectedItem("color_map");
			syncingUi = false;
		}

		Color initial = new Color(clampByte(d(rSpinner)), clampByte(d(gSpinner)), clampByte(d(bSpinner)));
		Color chosen = JColorChooser.showDialog(this, "Ajouter une couleur au color_map", initial);
		if (chosen == null) {
			return;
		}

		String current = normalizeColorMap(colorMapField.getText());
		List<String> colorSpecs = extractColorMapSpecs(current);

		String newSpec = String.format(Locale.ROOT, "color rgb <%s, %s, %s>", fmt(chosen.getRed() / 255.0),
				fmt(chosen.getGreen() / 255.0), fmt(chosen.getBlue() / 255.0));
		colorSpecs.add(newSpec);

		String redistributed = redistributeColorMapStops(colorSpecs);

		syncingUi = true;
		colorMapField.setText(redistributed);
		rSpinner.setValue(chosen.getRed() / 255.0);
		gSpinner.setValue(chosen.getGreen() / 255.0);
		bSpinner.setValue(chosen.getBlue() / 255.0);
		syncingUi = false;

		updatePigmentControlsState();
		if (!rawOverrideCheck.isSelected()) {
			rebuildPovCodeFromForm();
		}
	}

	private static List<String> extractColorMapSpecs(String raw) {
		List<String> specs = new ArrayList<>();
		if (raw == null || raw.isBlank()) {
			return specs;
		}
		Matcher m = MAP_ENTRY_PATTERN.matcher(raw);
		while (m.find()) {
			String spec = m.group(1)
				.trim();
			if (!spec.isEmpty()) {
				specs.add(spec);
			}
		}
		if (specs.isEmpty()) {
			String fallback = raw.replaceAll("[\\[\\]]", " ")
				.trim();
			if (!fallback.isEmpty()) {
				specs.add(fallback);
			}
		}
		return specs;
	}

	private static String redistributeColorMapStops(List<String> specs) {
		int n = specs.size();
		if (n == 0) {
			return "";
		}
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < n; i++) {
			double stop = (n == 1) ? 0.0 : (double) i / (n - 1);
			if (i > 0) {
				sb.append(' ');
			}
			sb.append('[')
				.append(String.format(Locale.ROOT, "%.2f", stop))
				.append(' ')
				.append(specs.get(i))
				.append(']');
		}
		return sb.toString();
	}

	private void scanIncludeTextures() {
		syncingUi = true;
		includeTexturesModel.removeAllElements();
		includeTexturesByName.clear();

		List<Path> searchDirs = collectIncludeDirectories();
		Set<String> candidates = new LinkedHashSet<>(includesToInject);
		candidates.addAll(DEFAULT_INCLUDE_FILES);

		for (String inc : candidates) {
			Path resolved = resolveIncludePath(inc, searchDirs);
			if (resolved == null || !Files.isRegularFile(resolved)) {
				continue;
			}
			try {
				String content = Files.readString(resolved, StandardCharsets.UTF_8);
				String stripped = content.replaceAll("(?s)/\\*.*?\\*/", " ")
					.replaceAll("//[^\\r\\n]*", " ");
				Matcher m = DECLARE_PATTERN.matcher(stripped);
				while (m.find()) {
					String ident = m.group(1);
					String kind = m.group(2);
					IncludeTextureEntry entry = new IncludeTextureEntry(ident, resolved.getFileName()
						.toString(), kind);
					if (includeTexturesByName.putIfAbsent(ident, entry) == null) {
						includeTexturesModel.addElement(entry);
					}
				}
			} catch (Exception ignored) {
			}
		}
		syncingUi = false;
	}

	private List<Path> collectIncludeDirectories() {
		Set<Path> dirs = new LinkedHashSet<>();

		if (bufferFile != null && bufferFile.getParentFile() != null) {
			addIfDirectory(dirs, bufferFile.getParentFile()
				.toPath());
		}

		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		if (cfg != null) {
			for (String rawPath : PovrayConfig.parseIncludePaths(cfg.povrayIncludePaths())) {
				addIfDirectory(dirs, Path.of(rawPath));
			}

			if (cfg.povray() != null && !cfg.povray()
				.isBlank()) {
				Path binPath = Path.of(cfg.povray()
					.trim())
					.toAbsolutePath()
					.normalize();
				Path parent = binPath.getParent();
				if (parent != null) {
					addIfDirectory(dirs, parent.resolveSibling("include"));
					if (parent.getParent() != null) {
						addIfDirectory(dirs, parent.getParent()
							.resolve("include"));
					}
				}
			}
		}

		splitAndAddDirs(dirs, System.getenv("POVINC"));
		String userHome = System.getProperty("user.home");
		if (userHome != null && !userHome.isBlank()) {
			addIfDirectory(dirs, Path.of(userHome, "OneDrive", "Documents", "POV-Ray", "v3.7", "include"));
			addIfDirectory(dirs, Path.of(userHome, "Documents", "POV-Ray", "v3.7", "include"));
		}

		return List.copyOf(dirs);
	}

	private static void splitAndAddDirs(Set<Path> dirs, String raw) {
		if (raw == null || raw.isBlank()) {
			return;
		}
		String sep = ";" + Pattern.quote(File.pathSeparator);
		for (String token : raw.split("[" + sep + "]")) {
			String trimmed = token.trim();
			if (!trimmed.isEmpty()) {
				addIfDirectory(dirs, Path.of(trimmed));
			}
		}
	}

	private static void addIfDirectory(Set<Path> dirs, Path candidate) {
		try {
			Path norm = candidate.toAbsolutePath()
				.normalize();
			if (Files.isDirectory(norm)) {
				dirs.add(norm);
			}
		} catch (Exception ignored) {
		}
	}

	private static Path resolveIncludePath(String inc, List<Path> dirs) {
		if (inc == null || inc.isBlank()) {
			return null;
		}
		Path direct = Path.of(inc.trim());
		if (direct.isAbsolute() && Files.isRegularFile(direct)) {
			return direct;
		}
		for (Path dir : dirs) {
			Path candidate = dir.resolve(inc.trim());
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	private void updatePigmentControlsState() {
		String mode = (String) pigmentModeCombo.getSelectedItem();
		String pattern = (String) patternCombo.getSelectedItem();
		boolean isIncludeRef = "INCLUDE_REF".equals(mode);
		boolean isColor = mode != null && mode.startsWith("COLOR_");
		boolean isAlpha = "COLOR_RGBT".equals(mode) || "COLOR_RGBF".equals(mode);
		boolean isPattern = "PATTERN_MAP".equals(mode);
		boolean isTwoColor = isPattern && isTwoColorTilePattern(pattern);
		boolean isThreeColor = isPattern && isThreeColorTilePattern(pattern);
		boolean isDiscreteTile = isTwoColor || isThreeColor;
		boolean isImage = "IMAGE_MAP".equals(mode);
		boolean imageAlphaActive = isImage && !"Aucun".equals(imageAlphaModeCombo.getSelectedItem());

		warpModeHint.setText(isPattern ? "Mode PATTERN_MAP actif : la chaine de warps est inseree dans le pigment."
				: isIncludeRef ? "Mode INCLUDE_REF actif : reference directe vers la texture de l'include."
						: "Inactif en " + mode + " : ajoutez un warp ou cliquez sur Activer PATTERN_MAP.");
		switchToPatternBtn.setEnabled(!isPattern);
		boolean hasWarpItems = !warpPipelineModel.isEmpty();
		warpPipelineList.setEnabled(isPattern || hasWarpItems);
		warpUpBtn.setEnabled(hasWarpItems);
		warpDownBtn.setEnabled(hasWarpItems);
		warpDelBtn.setEnabled(hasWarpItems);

		boolean c1Active = isColor || isDiscreteTile;
		colorPickerBtn.setEnabled(c1Active);
		rSpinner.setEnabled(c1Active);
		gSpinner.setEnabled(c1Active);
		bSpinner.setEnabled(c1Active);
		alphaSpinner.setEnabled(isAlpha || imageAlphaActive);

		boolean c2Active = isTwoColor || isThreeColor;
		color2PickerBtn.setEnabled(c2Active);
		r2Spinner.setEnabled(c2Active);
		g2Spinner.setEnabled(c2Active);
		b2Spinner.setEnabled(c2Active);

		color3PickerBtn.setEnabled(isThreeColor);
		r3Spinner.setEnabled(isThreeColor);
		g3Spinner.setEnabled(isThreeColor);
		b3Spinner.setEnabled(isThreeColor);

		patternCombo.setEnabled(isPattern);
		patternHintLabel.setText(
				isPattern ? PATTERN_HINTS.getOrDefault(pattern, "Motif continu avec color_map / pigment_map.") : " ");
		agateTurbEnabledCheck.setEnabled(isPattern && "agate".equals(pattern));
		agateTurbSpinner.setEnabled(isPattern && "agate".equals(pattern) && agateTurbEnabledCheck.isSelected());

		boolean allowExtra = isPattern && !"checker".equals(pattern) && !"hexagon".equals(pattern);
		patternExtraField.setEnabled(allowExtra);

		boolean mapEnabled = isPattern && !isDiscreteTile;
		mapKindCombo.setEnabled(mapEnabled);
		colorMapField.setEnabled(mapEnabled);
		addColorMapEntryBtn.setEnabled(mapEnabled && "color_map".equals(mapKindCombo.getSelectedItem()));

		boolean allowWaveFreqPhase = isPattern && !isDiscreteTile;
		frequencyEnabledCheck.setEnabled(allowWaveFreqPhase);
		frequencySpinner.setEnabled(allowWaveFreqPhase && frequencyEnabledCheck.isSelected());
		phaseEnabledCheck.setEnabled(allowWaveFreqPhase);
		phaseSpinner.setEnabled(allowWaveFreqPhase && phaseEnabledCheck.isSelected());
		waveFormCombo.setEnabled(allowWaveFreqPhase);
		polyWaveSpinner.setEnabled(allowWaveFreqPhase && "poly_wave".equals(waveFormCombo.getSelectedItem()));

		turbEnabledCheck.setEnabled(isPattern);
		boolean turbOn = isPattern && turbEnabledCheck.isSelected();
		turbAmountField.setEnabled(turbOn);
		turbOctavesSpinner.setEnabled(turbOn);
		turbLambdaSpinner.setEnabled(turbOn);
		turbOmegaSpinner.setEnabled(turbOn);

		imageTypeCombo.setEnabled(isImage);
		imagePathField.setEnabled(isImage);
		mapTypeCombo.setEnabled(isImage && !uvMappingCheck.isSelected());
		imageAlphaModeCombo.setEnabled(isImage);
		uvMappingCheck.setEnabled(isImage);
		onceCheck.setEnabled(isImage);
		interpolateSpinner.setEnabled(isImage);
	}

	private void updateNormalControlsState() {
		boolean en = normalEnabledCheck.isSelected();
		String npat = (String) normalPatternCombo.getSelectedItem();
		boolean hasMap = !normalMapField.getText()
			.trim()
			.isEmpty();
		boolean supportsMap = en && (hasMap || !NON_MAP_NORMAL_PATTERNS.contains(npat));
		normalPatternCombo.setEnabled(en);
		bumpSizeSpinner.setEnabled(en && !hasMap);
		normalAccuracySpinner.setEnabled(en);
		normalMapField.setEnabled(supportsMap);
		normalTransField.setEnabled(en);
	}

	private void updateFinishControlsState() {
		boolean ref = reflectionEnabledCheck.isSelected();
		reflMinSpinner.setEnabled(ref);
		reflMaxSpinner.setEnabled(ref);
		reflExponentSpinner.setEnabled(ref);
		metallicCheck.setEnabled(ref);
		fresnelCheck.setEnabled(ref);

		boolean irid = iridEnabledCheck.isSelected();
		iridAmountSpinner.setEnabled(irid);
		iridThicknessSpinner.setEnabled(irid);
	}

	private void chooseImageFile() {
		JFileChooser fc = new JFileChooser(bufferFile != null ? bufferFile.getParentFile() : null);
		if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
			File chosen = fc.getSelectedFile();
			String lower = chosen.getName()
				.toLowerCase(Locale.ROOT);

			syncingUi = true;
			if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
				imageTypeCombo.setSelectedItem("jpeg");
			} else if (lower.endsWith(".png")) {
				imageTypeCombo.setSelectedItem("png");
			} else if (lower.endsWith(".tga")) {
				imageTypeCombo.setSelectedItem("tga");
			} else if (lower.endsWith(".gif")) {
				imageTypeCombo.setSelectedItem("gif");
			} else if (lower.endsWith(".tif") || lower.endsWith(".tiff")) {
				imageTypeCombo.setSelectedItem("tiff");
			} else if (lower.endsWith(".bmp")) {
				imageTypeCombo.setSelectedItem("sys");
			}

			String pathToUse = chosen.getAbsolutePath();
			if (bufferFile != null && bufferFile.getParentFile() != null) {
				try {
					Path base = bufferFile.getParentFile()
						.toPath()
						.toAbsolutePath()
						.normalize();
					Path target = chosen.toPath()
						.toAbsolutePath()
						.normalize();
					if (target.startsWith(base)) {
						pathToUse = base.relativize(target)
							.toString();
					}
				} catch (Exception ignored) {
				}
			}
			imagePathField.setText(pathToUse);
			syncingUi = false;

			updatePigmentControlsState();
			if (!rawOverrideCheck.isSelected()) {
				rebuildPovCodeFromForm();
			}
		}
	}

	private void rebuildPovCodeFromForm() {
		String ident = sanitizeIdent(nameField.getText());
		String mode = (String) pigmentModeCombo.getSelectedItem();

		if ("INCLUDE_REF".equals(mode)) {
			IncludeTextureEntry entry = includeTexturesByName.get(ident);
			StringBuilder sb = new StringBuilder();
			if (entry != null) {
				sb.append("// Source : ")
					.append(entry.includeFile())
					.append("\n");
			}
			sb.append("texture { ")
				.append(ident);
			appendTransform(sb, " ", "scale", texScaleField.getText());
			appendTransform(sb, " ", "rotate", texRotateField.getText());
			appendTransform(sb, " ", "translate", texTranslateField.getText());
			sb.append(" }\n");
			syncingUi = true;
			povCodeArea.setText(sb.toString());
			syncingUi = false;
			return;
		}

		StringBuilder sb = new StringBuilder();
		sb.append("#declare ")
			.append(ident)
			.append(" = texture {\n");

		sb.append("    pigment {\n");
		if ("IMAGE_MAP".equals(mode)) {
			String rawImgPath = imagePathField.getText()
				.trim();
			if (rawImgPath.isEmpty()) {
				sb.append("        color rgb <0.85, 0.25, 0.65> // Choisir une image ci-dessus\n");
			} else {
				if (uvMappingCheck.isSelected()) {
					sb.append("        uv_mapping\n");
				}
				String selectedMap = (String) mapTypeCombo.getSelectedItem();
				int mapType = (selectedMap != null && !selectedMap.isEmpty())
						? Character.getNumericValue(selectedMap.charAt(0))
						: 1;

				sb.append("        image_map {\n");
				sb.append("            ")
					.append(imageTypeCombo.getSelectedItem())
					.append(" \"")
					.append(escapePath(rawImgPath))
					.append("\"\n");
				if (!uvMappingCheck.isSelected()) {
					sb.append("            map_type ")
						.append(mapType)
						.append("\n");
				}
				if (onceCheck.isSelected()) {
					sb.append("            once\n");
				}
				sb.append("            interpolate ")
					.append(((Integer) interpolateSpinner.getValue()).intValue())
					.append("\n");

				String alphaMode = (String) imageAlphaModeCombo.getSelectedItem();
				double alpha = d(alphaSpinner);
				if (alpha > 1e-6 && alphaMode != null && !"Aucun".equals(alphaMode)) {
					sb.append("            ")
						.append(alphaMode)
						.append(" ")
						.append(fmt(alpha))
						.append("\n");
				}
				sb.append("        }\n");
			}
		} else if ("PATTERN_MAP".equals(mode)) {
			String pattern = (String) patternCombo.getSelectedItem();
			if (pattern == null || pattern.isBlank()) {
				pattern = "bozo";
			}
			sb.append("        ")
				.append(pattern)
				.append("\n");

			if ("agate".equals(pattern) && agateTurbEnabledCheck.isSelected()) {
				sb.append("        agate_turb ")
					.append(fmt(d(agateTurbSpinner)))
					.append("\n");
			}

			if (isThreeColorTilePattern(pattern)) {
				sb.append("        color rgb <")
					.append(fmt(d(rSpinner)))
					.append(", ")
					.append(fmt(d(gSpinner)))
					.append(", ")
					.append(fmt(d(bSpinner)))
					.append(">,\n");
				sb.append("        color rgb <")
					.append(fmt(d(r2Spinner)))
					.append(", ")
					.append(fmt(d(g2Spinner)))
					.append(", ")
					.append(fmt(d(b2Spinner)))
					.append(">,\n");
				sb.append("        color rgb <")
					.append(fmt(d(r3Spinner)))
					.append(", ")
					.append(fmt(d(g3Spinner)))
					.append(", ")
					.append(fmt(d(b3Spinner)))
					.append(">\n");
			} else if (isTwoColorTilePattern(pattern)) {
				sb.append("        color rgb <")
					.append(fmt(d(rSpinner)))
					.append(", ")
					.append(fmt(d(gSpinner)))
					.append(", ")
					.append(fmt(d(bSpinner)))
					.append(">,\n");
				sb.append("        color rgb <")
					.append(fmt(d(r2Spinner)))
					.append(", ")
					.append(fmt(d(g2Spinner)))
					.append(", ")
					.append(fmt(d(b2Spinner)))
					.append(">\n");
				if ("brick".equals(pattern)) {
					appendTrimmed(sb, "        ", patternExtraField.getText());
				}
			} else {
				appendTrimmed(sb, "        ", patternExtraField.getText());
				String cm = normalizeColorMap(colorMapField.getText());
				if (!cm.isEmpty()) {
					sb.append("        ")
						.append(mapKindCombo.getSelectedItem())
						.append(" { ")
						.append(cm)
						.append(" }\n");
				}
				double freq = d(frequencySpinner);
				if (frequencyEnabledCheck.isSelected() && Math.abs(freq - 1.0) > 1e-6) {
					sb.append("        frequency ")
						.append(fmt(freq))
						.append("\n");
				}
				double phase = d(phaseSpinner);
				if (phaseEnabledCheck.isSelected() && Math.abs(phase) > 1e-6) {
					sb.append("        phase ")
						.append(fmt(phase))
						.append("\n");
				}
				String wave = (String) waveFormCombo.getSelectedItem();
				if (wave != null && !"<defaut>".equals(wave)) {
					if ("poly_wave".equals(wave)) {
						sb.append("        poly_wave ")
							.append(fmt(d(polyWaveSpinner)))
							.append("\n");
					} else {
						sb.append("        ")
							.append(wave)
							.append("\n");
					}
				}
			}

			if (turbEnabledCheck.isSelected() && !turbAmountField.getText()
				.trim()
				.isEmpty()) {
				sb.append("        turbulence ")
					.append(turbAmountField.getText()
						.trim())
					.append(" octaves ")
					.append(((Integer) turbOctavesSpinner.getValue()).intValue())
					.append(" lambda ")
					.append(fmt(d(turbLambdaSpinner)))
					.append(" omega ")
					.append(fmt(d(turbOmegaSpinner)))
					.append("\n");
			}

			for (int i = 0; i < warpPipelineModel.size(); i++) {
				sb.append("        ")
					.append(warpPipelineModel.get(i))
					.append("\n");
			}
		} else if ("COLOR_RGBT".equals(mode)) {
			sb.append("        color rgbt <")
				.append(fmt(d(rSpinner)))
				.append(", ")
				.append(fmt(d(gSpinner)))
				.append(", ")
				.append(fmt(d(bSpinner)))
				.append(", ")
				.append(fmt(d(alphaSpinner)))
				.append(">\n");
		} else if ("COLOR_RGBF".equals(mode)) {
			sb.append("        color rgbf <")
				.append(fmt(d(rSpinner)))
				.append(", ")
				.append(fmt(d(gSpinner)))
				.append(", ")
				.append(fmt(d(bSpinner)))
				.append(", ")
				.append(fmt(d(alphaSpinner)))
				.append(">\n");
		} else {
			sb.append("        color rgb <")
				.append(fmt(d(rSpinner)))
				.append(", ")
				.append(fmt(d(gSpinner)))
				.append(", ")
				.append(fmt(d(bSpinner)))
				.append(">\n");
		}
		appendTrimmed(sb, "        ", pigmentTransField.getText());
		sb.append("    }\n");

		if (normalEnabledCheck.isSelected()) {
			sb.append("    normal {\n");
			String npat = (String) normalPatternCombo.getSelectedItem();
			String nmap = normalMapField.getText()
				.trim();
			if (!nmap.isEmpty() && !NON_MAP_NORMAL_PATTERNS.contains(npat)) {
				sb.append("        ")
					.append(npat)
					.append("\n");
				sb.append("        normal_map { ")
					.append(nmap)
					.append(" }\n");
			} else {
				sb.append("        ")
					.append(npat)
					.append(" ")
					.append(fmt(d(bumpSizeSpinner)))
					.append("\n");
			}
			sb.append("        accuracy ")
				.append(fmt(d(normalAccuracySpinner)))
				.append("\n");
			appendTrimmed(sb, "        ", normalTransField.getText());
			sb.append("    }\n");
		}

		sb.append("    finish {\n");
		sb.append("        ambient ")
			.append(fmt(d(ambientSpinner)))
			.append("\n");
		sb.append("        emission ")
			.append(fmt(d(emissionSpinner)))
			.append("\n");
		sb.append("        diffuse ")
			.append(fmt(d(diffuseSpinner)))
			.append("\n");
		sb.append("        brilliance ")
			.append(fmt(d(brillianceSpinner)))
			.append("\n");
		if (usePhongCheck.isSelected()) {
			sb.append("        phong ")
				.append(fmt(d(highlightSpinner)))
				.append(" phong_size ")
				.append(fmt(d(highlightSizeSpinner)))
				.append("\n");
		} else {
			sb.append("        specular ")
				.append(fmt(d(highlightSpinner)))
				.append(" roughness ")
				.append(fmt(d(highlightSizeSpinner)))
				.append("\n");
		}
		if (reflectionEnabledCheck.isSelected()) {
			sb.append("        reflection { ");
			if (fresnelCheck.isSelected()) {
				sb.append("fresnel ");
			}
			sb.append(fmt(d(reflMinSpinner)))
				.append(", ")
				.append(fmt(d(reflMaxSpinner)));
			if (metallicCheck.isSelected()) {
				sb.append(" metallic");
			}
			sb.append(" exponent ")
				.append(fmt(d(reflExponentSpinner)))
				.append(" }\n");
		}
		if (iridEnabledCheck.isSelected()) {
			sb.append("        irid { ")
				.append(fmt(d(iridAmountSpinner)))
				.append(" thickness ")
				.append(fmt(d(iridThicknessSpinner)))
				.append(" }\n");
		}
		sb.append("    }\n");

		appendTransform(sb, "    ", "scale", texScaleField.getText());
		appendTransform(sb, "    ", "rotate", texRotateField.getText());
		appendTransform(sb, "    ", "translate", texTranslateField.getText());

		sb.append("}\n");

		syncingUi = true;
		povCodeArea.setText(sb.toString());
		syncingUi = false;
	}

	private static String normalizeColorMap(String raw) {
		if (raw == null) {
			return "";
		}
		String trimmed = raw.trim();
		if (trimmed.isEmpty() || trimmed.contains("[")) {
			return trimmed;
		}
		String[] parts = trimmed.split("\\s*,\\s*(?=\\d|\\.)");
		if (parts.length < 2) {
			return trimmed;
		}
		StringBuilder out = new StringBuilder();
		for (String part : parts) {
			String entry = part.trim();
			if (entry.isEmpty()) {
				continue;
			}
			if (out.length() > 0) {
				out.append(' ');
			}
			if (!entry.startsWith("[")) {
				out.append('[');
			}
			out.append(entry);
			if (!entry.endsWith("]")) {
				out.append(']');
			}
		}
		return out.toString();
	}

	private static boolean isTwoColorTilePattern(String pattern) {
		return pattern != null && TWO_COLOR_PATTERNS.contains(pattern);
	}

	private static boolean isThreeColorTilePattern(String pattern) {
		return pattern != null && THREE_COLOR_PATTERNS.contains(pattern);
	}

	private String buildPreviewScene() {
		String ident = sanitizeIdent(nameField.getText());
		String mode = (String) pigmentModeCombo.getSelectedItem();
		StringBuilder sb = new StringBuilder();
		sb.append("#version 3.7;\n");
		sb.append("global_settings { assumed_gamma 1.0 }\n");
		for (String inc : includesToInject) {
			sb.append("#include \"")
				.append(escapePath(inc))
				.append("\"\n");
		}

		boolean isIncludeRef = "INCLUDE_REF".equals(mode);
		if (isIncludeRef) {
			IncludeTextureEntry entry = includeTexturesByName.get(ident);
			if (entry != null && !includesToInject.contains(entry.includeFile())) {
				sb.append("#include \"")
					.append(escapePath(entry.includeFile()))
					.append("\"\n");
			}
		} else {
			sb.append("\n")
				.append(povCodeArea.getText())
				.append("\n");
		}

		String texClause = isIncludeRef ? povCodeArea.getText()
			.trim() : "texture { " + ident + " }";

		sb.append("camera { location <0, 2.6, -9.8> look_at <0, 0.0, 0> right x up y angle 36 }\n");
		sb.append("light_source { <-6, 9, -8> color rgb <1.25, 1.22, 1.18> }\n");
		sb.append("light_source { <7, 4, -5> color rgb <0.35, 0.42, 0.52> }\n");
		sb.append("background { color rgb <0.16, 0.18, 0.22> }\n");
		sb.append("plane { y, -2.5 pigment { color rgb <0.28, 0.30, 0.34> } finish { ambient 0.1 diffuse 0.6 } }\n\n");

		sb.append("box { <-0.95, -0.95, -0.95>, <0.95, 0.95, 0.95> ")
			.append(texClause)
			.append(" scale 0.82 translate <-1.35, 1.15, 0> }\n");

		sb.append("sphere { <0, 0, 0>, 0.86 ")
			.append(texClause)
			.append(" translate <1.35, 1.15, 0> }\n");

		sb.append("torus { 0.68, 0.26 ")
			.append(texClause)
			.append(" rotate <58, 18, 0> translate <-1.35, -1.10, 0> }\n");

		sb.append("cone { <0, -0.88, 0>, 0.85, <0, 0.88, 0>, 0.05 ")
			.append(texClause)
			.append(" translate <1.35, -1.10, 0> }\n");

		return sb.toString();
	}

	private void startSphereRender() {
		int width = ((Integer) renderWidthSpinner.getValue()).intValue();
		int height = width;
		syncingUi = true;
		renderHeightSpinner.setValue(height);
		syncingUi = false;
		boolean aa = aaCheck.isSelected();

		renderBtn.setEnabled(false);
		logArea.setText("Rendu en cours...\n");

		new SwingWorker<PovrayIncludeLibrary.RenderResult, String>() {
			@Override
			protected PovrayIncludeLibrary.RenderResult doInBackground() throws Exception {
				File workDir = new File(System.getProperty("java.io.tmpdir"));
				Files.createDirectories(workDir.toPath());

				File sceneFile = new File(workDir, "_jedit_tex_preview.pov");
				File outPng = new File(workDir, "_jedit_tex_preview.png");
				Files.writeString(sceneFile.toPath(), buildPreviewScene(), StandardCharsets.UTF_8);

				return PovrayIncludeLibrary.render(bufferFile, sceneFile, outPng, width, height, aa,
						StandardCharsets.UTF_8, this::publish);
			}

			@Override
			protected void process(List<String> chunks) {
				for (String line : chunks) {
					logArea.append(line + System.lineSeparator());
				}
				logArea.setCaretPosition(logArea.getDocument()
					.getLength());
			}

			@Override
			protected void done() {
				renderBtn.setEnabled(true);
				try {
					PovrayIncludeLibrary.RenderResult res = get();
					String report = (res.consoleOutput() != null && !res.consoleOutput()
						.isBlank()) ? res.consoleOutput()
								: "(Aucune sortie console ni fichier .log capture - code retour " + res.exitCode()
										+ ")";
					logArea.setText(report);
					logArea.setCaretPosition(logArea.getDocument()
						.getLength());

					Path png = res.outputImage();
					if (res.isSuccess() && png != null && Files.isRegularFile(png)) {
						ImageIcon icon = new ImageIcon(png.toAbsolutePath()
							.toString());
						icon.getImage()
							.flush();
						previewPanel.setImage(icon.getImage());
					} else {
						previewPanel.setStatusText("Echec du rendu");
						JOptionPane.showMessageDialog(PovTextureEditorDialog.this,
								"Echec du rendu POV-Ray. Consultez le journal.", "Rendu 4 objets",
								JOptionPane.WARNING_MESSAGE);
					}
				} catch (Exception ex) {
					previewPanel.setStatusText("Erreur de rendu");
					logArea.append(System.lineSeparator() + "Exception : " + ex.getMessage());
				}
			}
		}.execute();
	}

	private static String meshTargetKey(PovrayIncludeLibrary.Mesh2TextureInfo info) {
		String src = info.sourceFile() != null ? info.sourceFile()
			.toAbsolutePath()
			.normalize()
			.toString() : "<buffer>";
		return src + "#" + info.listStart() + ":" + info.listEnd() + ":" + info.identifier();
	}

	private static void sortTargetsDescending(List<PovrayIncludeLibrary.Mesh2TextureInfo> list) {
		if (list == null || list.size() <= 1) {
			return;
		}
		list.sort((a, b) -> Integer.compare(b.listStart(), a.listStart()));
	}

	private static String applyPatchesDescending(String source, List<PovrayIncludeLibrary.Mesh2TextureInfo> targets,
			Map<String, Map<Integer, String>> stagedMappingsByKey) {
		String current = source;
		int prevStart = Integer.MAX_VALUE;
		for (PovrayIncludeLibrary.Mesh2TextureInfo info : targets) {
			if (info.listEnd() > prevStart) {
				throw new IllegalStateException("Chevauchement de texture_list sur " + info.identifier());
			}
			Map<Integer, String> mapping = stagedMappingsByKey.get(meshTargetKey(info));
			current = PovrayIncludeLibrary.patchTextureListInSource(current, info, mapping);
			prevStart = info.listStart();
		}
		return current;
	}

	private static List<String> extractSourceTextures(String source, List<String> fallbackDeclared,
			DefaultComboBoxModel<IncludeTextureEntry> includeModel, String currentEditorIdent,
			boolean includeEditorIdent) {
		Set<String> found = new LinkedHashSet<>();
		if (source != null && !source.isEmpty()) {
			String stripped = source.replaceAll("(?s)/\\*.*?\\*/", " ")
				.replaceAll("//[^\\r\\n]*", " ");
			Matcher decl = Pattern.compile(
					"(?m)^\\s*#(?:declare|local)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(?:texture|material|pigment)\\b")
				.matcher(stripped);
			while (decl.find()) {
				found.add(decl.group(1));
			}
			Matcher ref = Pattern.compile("\\btexture\\s*\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}")
				.matcher(stripped);
			while (ref.find()) {
				found.add(ref.group(1));
			}
		}
		if (fallbackDeclared != null) {
			found.addAll(fallbackDeclared);
		}
		if (includeModel != null) {
			for (int i = 0; i < includeModel.getSize(); i++) {
				IncludeTextureEntry entry = includeModel.getElementAt(i);
				if (entry != null && "texture".equals(entry.kind())) {
					found.add(entry.name());
				}
			}
		}
		List<String> ordered = new ArrayList<>();
		if (includeEditorIdent && currentEditorIdent != null && !currentEditorIdent.isBlank()) {
			ordered.add(currentEditorIdent);
		}
		List<String> rest = new ArrayList<>(found);
		rest.removeAll(ordered);
		rest.sort(String.CASE_INSENSITIVE_ORDER);
		ordered.addAll(rest);
		return ordered;
	}

	private void openTextureListPatchDialog() {
		String bufferText = (view != null && view.getBuffer() != null) ? view.getBuffer()
			.getText(0, view.getBuffer()
				.getLength()) : "";
		List<PovrayIncludeLibrary.Mesh2TextureInfo> targets = PovrayIncludeLibrary.findMesh2TextureLists(bufferFile,
				bufferText);

		if (targets.isEmpty()) {
			JOptionPane.showMessageDialog(this,
					"Aucun bloc mesh2 contenant texture_list n'a ete trouve dans le buffer ni dans ses #include.",
					"Patcher texture_list", JOptionPane.INFORMATION_MESSAGE);
			return;
		}

		List<String> declared = PovrayIncludeLibrary.parseDeclaredTextures(bufferText);
		String currentEditorIdent = sanitizeIdent(nameField.getText());
		boolean includeEditorIdent = !"INCLUDE_REF".equals(pigmentModeCombo.getSelectedItem());
		List<String> availableTextures = extractSourceTextures(bufferText, declared, includeTexturesModel,
				currentEditorIdent, includeEditorIdent);

		Map<String, PovrayIncludeLibrary.Mesh2TextureInfo> targetsByKey = new LinkedHashMap<>();
		List<ActiveSlotRow> rows = new ArrayList<>();

		for (PovrayIncludeLibrary.Mesh2TextureInfo info : targets) {
			String key = meshTargetKey(info);
			targetsByKey.put(key, info);
			String meshLabel = info.toString();
			boolean hasIndices = info.hasFaceTextureIndices();
			for (PovrayIncludeLibrary.Mesh2TextureSlot slot : info.slots()) {
				if (hasIndices && !slot.isUsed()) {
					continue;
				}
				String rawBlock = slot.rawTextureBlock();
				Matcher simpleRef = SIMPLE_TEXTURE_REF_PATTERN.matcher(rawBlock != null ? rawBlock : "");
				boolean isSimple = simpleRef.matches();
				String currentTex = isSimple ? simpleRef.group(1)
						: (availableTextures.isEmpty() ? "" : availableTextures.get(0));
				rows.add(new ActiveSlotRow(key, meshLabel, info, slot.index(), slot.faceCount(), currentTex, isSimple));
			}
		}

		if (rows.isEmpty()) {
			JOptionPane.showMessageDialog(this, "Aucun slot actif detecte dans les blocs mesh2.",
					"Patcher texture_list", JOptionPane.INFORMATION_MESSAGE);
			return;
		}

		DefaultTableModel tableModel = new DefaultTableModel(
				new Object[] { "Modifie", "Mesh2", "Slot actif", "Texture" }, 0) {
			private static final long serialVersionUID = 1L;

			@Override
			public boolean isCellEditable(int row, int column) {
				return column == 3;
			}
		};

		JComboBox<String> textureCombo = new JComboBox<>(availableTextures.toArray(new String[0]));
		textureCombo.setEditable(false);

		JTable table = new JTable(tableModel);
		table.setRowHeight(24);
		table.getColumnModel()
			.getColumn(0)
			.setMaxWidth(75);
		table.getColumnModel()
			.getColumn(2)
			.setMaxWidth(140);
		table.getColumnModel()
			.getColumn(3)
			.setCellEditor(new DefaultCellEditor(textureCombo));

		final boolean[] rebuilding = { false };
		JLabel summaryLabel = new JLabel("0 modification");

		Runnable updateSummary = () -> {
			int modRows = 0;
			Set<String> modMeshes = new LinkedHashSet<>();
			for (ActiveSlotRow r : rows) {
				if (r.isModified()) {
					modRows++;
					modMeshes.add(r.meshKey);
				}
			}
			summaryLabel.setText(modMeshes.size() + " mesh2 modifie(s), " + modRows + " slot(s)");
		};

		Runnable rebuildTable = () -> {
			rebuilding[0] = true;
			try {
				rows.sort(Comparator.comparing((ActiveSlotRow r) -> !r.isModified())
					.thenComparing(r -> r.meshLabel, String.CASE_INSENSITIVE_ORDER)
					.thenComparingInt(r -> r.slotIndex));
				tableModel.setRowCount(0);
				for (ActiveSlotRow r : rows) {
					tableModel.addRow(new Object[] { r.isModified() ? "Oui" : "", r.meshLabel,
							"[" + r.slotIndex + "] (" + r.faceCount + " f.)", r.currentTexture });
				}
				updateSummary.run();
			} finally {
				rebuilding[0] = false;
			}
		};

		rebuildTable.run();

		tableModel.addTableModelListener(ev -> {
			if (rebuilding[0] || ev.getType() != TableModelEvent.UPDATE || ev.getColumn() != 3) {
				return;
			}
			int rowIdx = ev.getFirstRow();
			if (rowIdx < 0 || rowIdx >= rows.size()) {
				return;
			}
			ActiveSlotRow r = rows.get(rowIdx);
			String chosen = Objects.toString(tableModel.getValueAt(rowIdx, 3), "");
			if (!chosen.isEmpty() && availableTextures.contains(chosen)) {
				r.currentTexture = chosen;
				SwingUtilities.invokeLater(rebuildTable);
			}
		});

		JDialog dlg = new JDialog(this, "Assigner textures aux slots actifs (mesh2)", true);
		dlg.setLayout(new BorderLayout(8, 8));
		((JComponent) dlg.getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		top.add(new JLabel("Textures disponibles dans le source : " + availableTextures.size()));
		top.add(summaryLabel);
		dlg.add(top, BorderLayout.NORTH);
		dlg.add(new JScrollPane(table), BorderLayout.CENTER);

		JCheckBox backupCheck = new JCheckBox("Creer un fichier .bak (si .inc externe)", true);
		JButton applyBtn = new JButton("Appliquer");
		JButton cancelBtn = new JButton("Annuler");
		cancelBtn.addActionListener(e -> dlg.dispose());

		applyBtn.addActionListener(e -> {
			if (table.isEditing()) {
				table.getCellEditor()
					.stopCellEditing();
			}
			Map<String, Map<Integer, String>> stagedMappingsByKey = new LinkedHashMap<>();
			for (ActiveSlotRow r : rows) {
				if (r.isModified() && targetsByKey.containsKey(r.meshKey)) {
					stagedMappingsByKey.computeIfAbsent(r.meshKey, k -> new LinkedHashMap<>())
						.put(r.slotIndex, r.currentTexture);
				}
			}
			if (stagedMappingsByKey.isEmpty()) {
				dlg.dispose();
				return;
			}

			try {
				List<PovrayIncludeLibrary.Mesh2TextureInfo> bufferTargets = new ArrayList<>();
				Map<Path, List<PovrayIncludeLibrary.Mesh2TextureInfo>> fileTargets = new LinkedHashMap<>();

				for (String key : stagedMappingsByKey.keySet()) {
					PovrayIncludeLibrary.Mesh2TextureInfo info = targetsByKey.get(key);
					if (info.sourceFile() == null) {
						bufferTargets.add(info);
					} else {
						Path norm = info.sourceFile()
							.toAbsolutePath()
							.normalize();
						fileTargets.computeIfAbsent(norm, k -> new ArrayList<>())
							.add(info);
					}
				}

				if (!bufferTargets.isEmpty() && view != null && view.getBuffer() != null && view.getBuffer()
					.isEditable()) {
					sortTargetsDescending(bufferTargets);
					String updated = applyPatchesDescending(bufferText, bufferTargets, stagedMappingsByKey);
					if (!updated.equals(bufferText)) {
						JEditBuffer buf = view.getBuffer();
						buf.beginCompoundEdit();
						try {
							buf.remove(0, buf.getLength());
							buf.insert(0, updated);
						} finally {
							buf.endCompoundEdit();
						}
					}
				}

				for (Map.Entry<Path, List<PovrayIncludeLibrary.Mesh2TextureInfo>> fileEntry : fileTargets.entrySet()) {
					Path incPath = fileEntry.getKey();
					List<PovrayIncludeLibrary.Mesh2TextureInfo> infos = fileEntry.getValue();
					sortTargetsDescending(infos);
					String incSource = Files.readString(incPath, StandardCharsets.UTF_8);
					String updatedInc = applyPatchesDescending(incSource, infos, stagedMappingsByKey);
					if (!updatedInc.equals(incSource)) {
						if (backupCheck.isSelected()) {
							Path bakPath = incPath.resolveSibling(incPath.getFileName() + ".bak");
							Files.copy(incPath, bakPath, StandardCopyOption.REPLACE_EXISTING);
						}
						Files.writeString(incPath, updatedInc, StandardCharsets.UTF_8);
					}
				}
				dlg.dispose();
			} catch (Exception ex) {
				JOptionPane.showMessageDialog(dlg, "Erreur lors du patch : " + ex.getMessage(), "Patcher texture_list",
						JOptionPane.ERROR_MESSAGE);
			}
		});

		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
		bottom.add(backupCheck);
		bottom.add(applyBtn);
		bottom.add(cancelBtn);
		dlg.add(bottom, BorderLayout.SOUTH);

		dlg.setSize(820, 520);
		dlg.setLocationRelativeTo(this);
		dlg.setVisible(true);
	}

	private void insertIntoBuffer() {
		if (view == null || view.getTextArea() == null) {
			return;
		}
		JEditBuffer buf = view.getBuffer();
		if (buf == null || !buf.isEditable()) {
			return;
		}
		String text = povCodeArea.getText();
		int caret = view.getTextArea()
			.getCaretPosition();
		buf.beginCompoundEdit();
		try {
			buf.insert(caret, text);
		} finally {
			buf.endCompoundEdit();
		}
		dispose();
	}

	private static void appendTrimmed(StringBuilder sb, String indent, String raw) {
		if (raw != null && !raw.isBlank()) {
			sb.append(indent)
				.append(raw.trim())
				.append("\n");
		}
	}

	private static void appendTransform(StringBuilder sb, String indent, String kw, String raw) {
		if (raw != null && !raw.isBlank()) {
			sb.append(indent)
				.append(kw)
				.append(" ")
				.append(raw.trim())
				.append("\n");
		}
	}

	private static String sanitizeIdent(String raw) {
		String s = (raw == null || raw.isBlank()) ? "Tex_Custom"
				: raw.trim()
					.replaceAll("[^A-Za-z0-9_]", "_");
		return (Character.isLetter(s.charAt(0)) || s.charAt(0) == '_') ? s : "T_" + s;
	}

	private static String escapePath(String p) {
		return p == null ? ""
				: p.replace("\\", "/")
					.replace("\"", "\\\"");
	}

	private static double d(JSpinner sp) {
		return ((Number) sp.getValue()).doubleValue();
	}

	private static int clampByte(double v) {
		return (int) Math.max(0, Math.min(255, Math.round(v * 255.0)));
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.4f", v);
	}
}