package org.rodoco.jedit.plugins.povray;

import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.io.File;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JTextField;
import org.gjt.sp.jedit.AbstractOptionPane;
import org.gjt.sp.jedit.jEdit;
import org.rodoco.jedit.plugins.povray.PovrayConfig.ToolBinaries;

public class PovrayOptionPane extends AbstractOptionPane {

	private static final long serialVersionUID = 1L;

	private JTextField povrayField;
	private JTextField povrayArgsField;
	private JTextField povrayIncludePathsField;

	public PovrayOptionPane() {
		super("povray");
	}

	@Override
	protected void _init() {
		ToolBinaries current = PovrayConfig.load();

		povrayField = new JTextField(current.povray(), 28);
		povrayArgsField = new JTextField(current.povrayArgs(), 28);
		povrayIncludePathsField = new JTextField(current.povrayIncludePaths(), 28);
		povrayIncludePathsField.setToolTipText(jEdit.getProperty("options.povray.includes.tooltip"));

		addBinaryRow(0, jEdit.getProperty("options.povray.binary.label"), povrayField);
		addFieldRow(1, jEdit.getProperty("options.povray.args.label"), povrayArgsField);
		addDirectoryListRow(2, jEdit.getProperty("options.povray.includes.label"), povrayIncludePathsField);
	}

	@Override
	protected void _save() {
		ToolBinaries binaries = new ToolBinaries(
				povrayField.getText(),
				povrayArgsField.getText(),
				povrayIncludePathsField.getText());
		PovrayConfig.save(binaries);
	}

	private void addFieldRow(int row, String labelText, JTextField field) {
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(4, 4, 4, 4);
		gbc.anchor = GridBagConstraints.WEST;
		gbc.gridx = 0;
		gbc.gridy = row;
		add(new JLabel(labelText), gbc);

		gbc.gridwidth = 2;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		gbc.weightx = 1.0;
		gbc.gridx = 1;
		add(field, gbc);
	}

	private void addBinaryRow(int row, String labelText, JTextField field) {
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(4, 4, 4, 4);
		gbc.anchor = GridBagConstraints.WEST;
		gbc.gridx = 0;
		gbc.gridy = row;
		add(new JLabel(labelText), gbc);

		gbc.fill = GridBagConstraints.HORIZONTAL;
		gbc.weightx = 1.0;
		gbc.gridx = 1;
		add(field, gbc);

		JButton browseButton = new JButton(jEdit.getProperty("options.povray.browse.label"));
		browseButton.addActionListener(e -> chooseBinary(field));

		gbc.fill = GridBagConstraints.NONE;
		gbc.weightx = 0.0;
		gbc.gridx = 2;
		add(browseButton, gbc);
	}

	private void addDirectoryListRow(int row, String labelText, JTextField field) {
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(4, 4, 4, 4);
		gbc.anchor = GridBagConstraints.WEST;
		gbc.gridx = 0;
		gbc.gridy = row;
		add(new JLabel(labelText), gbc);

		gbc.fill = GridBagConstraints.HORIZONTAL;
		gbc.weightx = 1.0;
		gbc.gridx = 1;
		add(field, gbc);

		JButton addDirButton = new JButton(jEdit.getProperty("options.povray.add-dir.label"));
		addDirButton.setToolTipText(jEdit.getProperty("options.povray.add-dir.tooltip"));
		addDirButton.addActionListener(e -> appendDirectory(field));

		gbc.fill = GridBagConstraints.NONE;
		gbc.weightx = 0.0;
		gbc.gridx = 2;
		add(addDirButton, gbc);
	}

	private void chooseBinary(JTextField targetField) {
		String current = targetField.getText().trim();
		JFileChooser chooser = new JFileChooser();
		chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
		if (!current.isEmpty()) {
			File currentFile = new File(current);
			if (currentFile.isFile()) {
				chooser.setSelectedFile(currentFile);
			} else if (currentFile.getParentFile() != null && currentFile.getParentFile().isDirectory()) {
				chooser.setCurrentDirectory(currentFile.getParentFile());
			}
		}
		if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
			targetField.setText(chooser.getSelectedFile().getAbsolutePath());
		}
	}

	private void appendDirectory(JTextField targetField) {
		JFileChooser chooser = new JFileChooser();
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);

		String current = targetField.getText().trim();
		if (!current.isEmpty()) {
			String[] parts = current.split(";");
			for (int i = parts.length - 1; i >= 0; i--) {
				String candidate = parts[i].trim();
				if (!candidate.isEmpty()) {
					File dir = new File(candidate);
					if (dir.isDirectory()) {
						chooser.setCurrentDirectory(dir);
						break;
					}
				}
			}
		}

		if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
			String selectedPath = chooser.getSelectedFile().getAbsolutePath();
			if (current.isEmpty()) {
				targetField.setText(selectedPath);
			} else if (current.endsWith(";")) {
				targetField.setText(current + selectedPath);
			} else {
				targetField.setText(current + ";" + selectedPath);
			}
		}
	}
}
