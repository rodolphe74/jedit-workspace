package org.rodoco.jedit.plugins.povray.texture;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Frame;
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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableModel;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.rodoco.jedit.plugins.povray.PovrayConfig;

public final class PovMesh2TextureAssignDialog extends JDialog {

	private static final long serialVersionUID = 7812349012345678901L;

	private static final Pattern SIMPLE_TEXTURE_REF_PATTERN = Pattern
			.compile("^\\s*texture\\s*\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}\\s*$");

	private static final Pattern DECLARE_PATTERN = Pattern
			.compile("#declare\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(texture|pigment)\\s*\\{", Pattern.MULTILINE);

	private static final List<String> DEFAULT_INCLUDE_FILES = List.of("textures.inc", "metals.inc", "golds.inc",
			"stones.inc", "woods.inc", "glass.inc");

	public record IncludeTextureEntry(String name, String includeFile, String kind) {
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
			return !Objects.equals(originalTexture, currentTexture);
		}
	}

	private final View view;
	private final File bufferFile;
	private final String bufferText;
	private final List<PovrayIncludeLibrary.Mesh2TextureInfo> targets;
	private final List<String> availableTextures;
	private final Map<String, PovrayIncludeLibrary.Mesh2TextureInfo> targetsByKey = new LinkedHashMap<>();
	private final List<ActiveSlotRow> rows = new ArrayList<>();

	private boolean initialized = false;

	/**
	 * Point d'entree autonome (depuis le menu du plugin jEdit).
	 */
	public static void showDialog(View view) {
		showDialog(view, view, List.of(), null);
	}

	/**
	 * Point d'entree complet (utilisable depuis le menu ou depuis
	 * PovTextureEditorDialog).
	 */
	public static void showDialog(Frame owner, View view, List<String> includesToInject, String priorityTextureIdent) {
		PovMesh2TextureAssignDialog dlg = new PovMesh2TextureAssignDialog(owner, view, includesToInject,
				priorityTextureIdent);
		if (dlg.initialized) {
			dlg.setVisible(true);
		} else {
			dlg.dispose();
		}
	}

	private PovMesh2TextureAssignDialog(Frame owner, View view, List<String> includesToInject,
			String priorityTextureIdent) {
		super(owner, "Assigner textures aux slots actifs (mesh2)", true);
		this.view = view;
		this.bufferFile = (view != null && view.getBuffer() != null && view.getBuffer().getPath() != null)
				? new File(view.getBuffer().getPath())
				: null;
		this.bufferText = (view != null && view.getBuffer() != null)
				? view.getBuffer().getText(0, view.getBuffer().getLength())
				: "";

		this.targets = PovrayIncludeLibrary.findMesh2TextureLists(bufferFile, bufferText);
		if (targets.isEmpty()) {
			JOptionPane.showMessageDialog(owner,
					"Aucun bloc mesh2 contenant texture_list n'a ete trouve dans le buffer ni dans ses #include.",
					"Assigner textures (mesh2)", JOptionPane.INFORMATION_MESSAGE);
			this.availableTextures = List.of();
			return;
		}

		List<String> declared = PovrayIncludeLibrary.parseDeclaredTextures(bufferText);
		Map<String, IncludeTextureEntry> includeEntries = scanIncludeTextures(bufferFile, includesToInject);
		this.availableTextures = extractSourceTextures(bufferText, declared, includeEntries.values(),
				priorityTextureIdent);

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
			JOptionPane.showMessageDialog(owner, "Aucun slot actif detecte dans les blocs mesh2.",
					"Assigner textures (mesh2)", JOptionPane.INFORMATION_MESSAGE);
			return;
		}

		buildUi();
		this.initialized = true;
		setSize(820, 520);
		setLocationRelativeTo(owner);
	}

	private void buildUi() {
		setLayout(new BorderLayout(8, 8));
		((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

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
		table.getColumnModel().getColumn(0).setMaxWidth(75);
		table.getColumnModel().getColumn(2).setMaxWidth(140);
		table.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(textureCombo));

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

		JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		top.add(new JLabel("Textures disponibles : " + availableTextures.size()));
		top.add(summaryLabel);
		add(top, BorderLayout.NORTH);
		add(new JScrollPane(table), BorderLayout.CENTER);

		JCheckBox backupCheck = new JCheckBox("Creer un fichier .bak (si .inc externe)", true);
		JButton applyBtn = new JButton("Appliquer");
		JButton cancelBtn = new JButton("Annuler");
		cancelBtn.addActionListener(e -> dispose());

		applyBtn.addActionListener(e -> {
			if (table.isEditing()) {
				table.getCellEditor().stopCellEditing();
			}
			applyPatches(backupCheck.isSelected());
		});

		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
		bottom.add(backupCheck);
		bottom.add(applyBtn);
		bottom.add(cancelBtn);
		add(bottom, BorderLayout.SOUTH);
	}

	private void applyPatches(boolean createBackup) {
		Map<String, Map<Integer, String>> stagedMappingsByKey = new LinkedHashMap<>();
		for (ActiveSlotRow r : rows) {
			if (r.isModified() && targetsByKey.containsKey(r.meshKey)) {
				stagedMappingsByKey.computeIfAbsent(r.meshKey, k -> new LinkedHashMap<>()).put(r.slotIndex,
						r.currentTexture);
			}
		}
		if (stagedMappingsByKey.isEmpty()) {
			dispose();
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
					Path norm = info.sourceFile().toAbsolutePath().normalize();
					fileTargets.computeIfAbsent(norm, k -> new ArrayList<>()).add(info);
				}
			}

			if (!bufferTargets.isEmpty() && view != null && view.getBuffer() != null && view.getBuffer().isEditable()) {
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
					if (createBackup) {
						Path bakPath = incPath.resolveSibling(incPath.getFileName() + ".bak");
						Files.copy(incPath, bakPath, StandardCopyOption.REPLACE_EXISTING);
					}
					Files.writeString(incPath, updatedInc, StandardCharsets.UTF_8);
				}
			}
			dispose();
		} catch (Exception ex) {
			JOptionPane.showMessageDialog(this, "Erreur lors du patch : " + ex.getMessage(),
					"Assigner textures (mesh2)", JOptionPane.ERROR_MESSAGE);
		}
	}

	private static String meshTargetKey(PovrayIncludeLibrary.Mesh2TextureInfo info) {
		String src = info.sourceFile() != null ? info.sourceFile().toAbsolutePath().normalize().toString() : "<buffer>";
		return src + "#" + info.listStart() + ":" + info.listEnd() + ":" + info.identifier();
	}

	private static void sortTargetsDescending(List<PovrayIncludeLibrary.Mesh2TextureInfo> list) {
		if (list != null && list.size() > 1) {
			list.sort((a, b) -> Integer.compare(b.listStart(), a.listStart()));
		}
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
			Iterable<IncludeTextureEntry> includeEntries, String priorityIdent) {
		Set<String> found = new LinkedHashSet<>();
		if (source != null && !source.isEmpty()) {
			String stripped = source.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\r\\n]*", " ");
			Matcher decl = Pattern.compile(
					"(?m)^\\s*#(?:declare|local)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(?:texture|material|pigment)\\b")
					.matcher(stripped);
			while (decl.find()) {
				found.add(decl.group(1));
			}
			Matcher ref = Pattern.compile("\\btexture\\s*\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}").matcher(stripped);
			while (ref.find()) {
				found.add(ref.group(1));
			}
		}
		if (fallbackDeclared != null) {
			found.addAll(fallbackDeclared);
		}
		if (includeEntries != null) {
			for (IncludeTextureEntry entry : includeEntries) {
				if (entry != null && "texture".equals(entry.kind())) {
					found.add(entry.name());
				}
			}
		}
		List<String> ordered = new ArrayList<>();
		if (priorityIdent != null && !priorityIdent.isBlank()) {
			ordered.add(priorityIdent);
		}
		List<String> rest = new ArrayList<>(found);
		rest.removeAll(ordered);
		rest.sort(String.CASE_INSENSITIVE_ORDER);
		ordered.addAll(rest);
		return ordered;
	}

	static Map<String, IncludeTextureEntry> scanIncludeTextures(File bufferFile, List<String> extraIncludes) {
		Map<String, IncludeTextureEntry> result = new LinkedHashMap<>();
		List<Path> searchDirs = collectIncludeDirectories(bufferFile);
		Set<String> candidates = new LinkedHashSet<>();
		if (extraIncludes != null) {
			candidates.addAll(extraIncludes);
		}
		candidates.addAll(DEFAULT_INCLUDE_FILES);

		for (String inc : candidates) {
			Path resolved = resolveIncludePath(inc, searchDirs);
			if (resolved == null || !Files.isRegularFile(resolved)) {
				continue;
			}
			try {
				String content = Files.readString(resolved, StandardCharsets.UTF_8);
				String stripped = content.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\r\\n]*", " ");
				Matcher m = DECLARE_PATTERN.matcher(stripped);
				while (m.find()) {
					String ident = m.group(1);
					String kind = m.group(2);
					result.putIfAbsent(ident, new IncludeTextureEntry(ident, resolved.getFileName().toString(), kind));
				}
			} catch (Exception ignored) {
			}
		}
		return result;
	}

	private static List<Path> collectIncludeDirectories(File bufferFile) {
		Set<Path> dirs = new LinkedHashSet<>();
		if (bufferFile != null && bufferFile.getParentFile() != null) {
			addIfDirectory(dirs, bufferFile.getParentFile().toPath());
		}

		PovrayConfig.ToolBinaries cfg = PovrayConfig.load();
		if (cfg != null) {
			for (String rawPath : PovrayConfig.parseIncludePaths(cfg.povrayIncludePaths())) {
				addIfDirectory(dirs, Path.of(rawPath));
			}
			if (cfg.povray() != null && !cfg.povray().isBlank()) {
				Path binPath = Path.of(cfg.povray().trim()).toAbsolutePath().normalize();
				Path parent = binPath.getParent();
				if (parent != null) {
					addIfDirectory(dirs, parent.resolveSibling("include"));
					if (parent.getParent() != null) {
						addIfDirectory(dirs, parent.getParent().resolve("include"));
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
			Path norm = candidate.toAbsolutePath().normalize();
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
}