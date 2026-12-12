/*
 * TabbedOptionDialog.java - Options Dialog with tabs. 
 * :tabSize=4:indentSize=4:noTabs=false:
 * :folding=explicit:collapseFolds=1:
 *
 * Copyright (C) 2005 Slava Pestov
 * Copyright (C) 2011 Alan Ezust
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place - Suite 330, Boston, MA  02111-1307, USA.
 */

package org.jedit.options;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.TextEvent;
import java.awt.event.TextListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;

import org.gjt.sp.jedit.GUIUtilities;
import org.gjt.sp.jedit.OptionGroup;
import org.gjt.sp.jedit.OptionPane;
import org.gjt.sp.jedit.jEdit;
import org.gjt.sp.jedit.gui.EnhancedDialog;
import org.gjt.sp.jedit.rco.EditorTheme;
import org.gjt.sp.jedit.rco.EditorThemeManager;

// {{{ TabbedOptionDialog class
/**
 * Replacement for OptionsDialog. It uses OptionGroupPane instead of
 * managing its own options.
 * 
 * @author ezust
 * 
 */

public class TabbedOptionDialog extends EnhancedDialog implements ActionListener, ChangeListener
{
	// {{{ Members
	JTabbedPane tabs;

	LinkedList<OptionPane> panes;
	Set<OptionPane> shownPanes;
	Map<OptionPane, OptionGroup> optionGroups = new HashMap<OptionPane, OptionGroup>();

	private JButton ok;

	private JButton cancel;

	private JButton apply;
	// }}}
	
	// {{{ TabbedOptionDialog constructor
	public TabbedOptionDialog(Frame frame, String name)
	{
		super(frame, jEdit.getProperty(name + ".title"), true);
		setName(name);
		setupTabs();

	} // }}}

	// {{{ TabbedOptionDialog constructor
	public TabbedOptionDialog(Dialog dialog, String name)
	{
		super(dialog, jEdit.getProperty(name + ".title"), true);
		setName(name);
		setupTabs();

	} // }}}

	// {{{ setSelectedIndex()
	public void setSelectedIndex(int index)
	{
		tabs.setSelectedIndex(index);
		
	} // }}}
	
	// {{{ setupTabs()
	void setupTabs()
	{
		panes = new LinkedList<OptionPane>();
		shownPanes = new HashSet<OptionPane>();
		tabs = new JTabbedPane();
		JPanel content = new JPanel(new BorderLayout());
		content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

		content.add(tabs, BorderLayout.CENTER);

		Box buttons = new Box(BoxLayout.X_AXIS);
		buttons.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
		buttons.add(Box.createGlue());

		ok = new JButton(jEdit.getProperty("common.ok"));
		ok.addActionListener(this);
		getRootPane().setDefaultButton(ok);
		cancel = new JButton(jEdit.getProperty("common.cancel"));
		cancel.addActionListener(this);
		apply = new JButton(jEdit.getProperty("common.apply"));
		apply.addActionListener(this);
		int width = Math.max(Math.max(ok.getPreferredSize().width, cancel.getPreferredSize().width), apply.getPreferredSize().width);
		ok.setPreferredSize(new Dimension(width, ok.getPreferredSize().height));
		cancel.setPreferredSize(new Dimension(width, cancel.getPreferredSize().height));
		apply.setPreferredSize(new Dimension(width, apply.getPreferredSize().height));
		
		buttons.add(ok);
		buttons.add(Box.createHorizontalStrut(6));
		buttons.add(cancel);
		buttons.add(Box.createHorizontalStrut(6));
		buttons.add(apply);

		content.add(buttons, BorderLayout.SOUTH);
		setContentPane(content);
		GUIUtilities.loadGeometry(this, getName());
		tabs.addChangeListener(this);

	} // }}}

	// {{{ actionPerformed()
	public void actionPerformed(ActionEvent evt)
	{
		Object source = evt.getSource();

		if (source == ok)
		{
			ok();
		}
		else if (source == cancel)
		{
			cancel();
		}
		else if (source == apply)
		{
			ok(false);
		}
	} // }}}

	// {{{ addOptionPane()
	public void addOptionPane(OptionPane pane)
	{
		panes.add(pane);
		JPanel panel = (JPanel) pane;
		tabs.addTab(pane.getName(), panel);

	} // }}}

	// {{{ addOptionGroup()
	public void addOptionGroup(OptionGroup group)
	{
		OptionGroupPane pane = new OptionGroupPane(group);
		// RCO
		optionGroups.put(pane, group);
		pane.addTextListener(new TitleChanger());
		addOptionPane(pane);
	} // }}}

	// {{{ ok()
	public void ok() {
		ok(true);
	}

	public void ok(boolean dispose) {
		GUIUtilities.saveGeometry(this, getName());

		for (OptionPane op : panes) {
			if (shownPanes.contains(op))
				op.save();
		}

		// RCO : si un thème a été appliqué pendant la passe de sauvegarde,
		// réappliquer ses styles résolus après les _save() des autres panneaux
		EditorTheme activeTheme = EditorThemeManager.getCurrentTheme();
		if (activeTheme != null && jEdit.getBooleanProperty("options.theme.justApplied", false)) {
			EditorThemeManager.applyResolvedStylesToJEdit(activeTheme, true);
		}
		jEdit.setBooleanProperty("options.theme.justApplied", false);

		// Trace placée après op.save() et après l'éventuelle réapplication du thème
		System.err.println("[TRACE] after panes save keyword1=" + jEdit.getProperty("view.style.keyword1"));

		/* This will fire the PROPERTIES_CHANGED event */
		jEdit.propertiesChanged();

		// Save settings to disk
		jEdit.saveSettings();

		// Reconstruire les panneaux déjà instanciés à partir des propriétés à jour
		rebuildExistingPanes();

		System.err.println("[TRACE] after rebuildExistingPanes keyword1=" + jEdit.getProperty("view.style.keyword1"));

		if (getRootPane() != null) {
			SwingUtilities.updateComponentTreeUI(getRootPane());
			getRootPane().revalidate();
			getRootPane().repaint();
		}

		// get rid of this dialog if necessary
		if (dispose)
			dispose();
	} // }}}// }}}
	
	
	
	// {{{ rebuildExistingPanes()
	// RCO
	private void rebuildExistingPanes() {
		int selectedIdx = tabs.getSelectedIndex();

		for (int i = 0; i < panes.size(); i++) {
			OptionPane oldPane = panes.get(i);
			if (!(oldPane instanceof java.awt.Component))
				continue;

			java.awt.Component oldComp = (java.awt.Component) oldPane;
			int tabIdx = tabs.indexOfComponent(oldComp);
			if (tabIdx < 0)
				continue;

			boolean wasShown = shownPanes.contains(oldPane);
			String title = tabs.getTitleAt(tabIdx);

			try {
				OptionPane newPane;
				if (optionGroups.containsKey(oldPane)) {
					OptionGroup group = optionGroups.get(oldPane);
					newPane = oldPane.getClass().getDeclaredConstructor(OptionGroup.class).newInstance(group);
					optionGroups.remove(oldPane);
					if (newPane instanceof OptionGroupPane) {
						optionGroups.put(newPane, group);
						((OptionGroupPane) newPane).addTextListener(new TitleChanger());
					}
				} else {
					newPane = oldPane.getClass().getDeclaredConstructor().newInstance();
				}

				newPane.init();
				System.err.println(newPane);

				panes.set(i, newPane);
				shownPanes.remove(oldPane);
				if (wasShown)
					shownPanes.add(newPane);

				if (newPane instanceof java.awt.Component) {
					tabs.setComponentAt(tabIdx, (java.awt.Component) newPane);
					tabs.setTitleAt(tabIdx, title);
				}
			} catch (Exception ex) {
				oldPane.init();
				SwingUtilities.updateComponentTreeUI(oldComp);
				oldComp.revalidate();
				oldComp.repaint();
			}
		}

		if (selectedIdx >= 0 && selectedIdx < tabs.getTabCount())
			tabs.setSelectedIndex(selectedIdx);
	} // }}}

//	// {{{ resetComponentThemeColors()
//	// RCO
//	private void resetComponentThemeColors(java.awt.Component comp) {
//		if (comp == null)
//			return;
//
//		if (comp instanceof javax.swing.JComponent) {
//			javax.swing.JComponent jcomp = (javax.swing.JComponent) comp;
//			// Efface les couleurs/polices fixées manuellement pour laisser l'UI et le thème
//			// reprendre la main
//			if (jcomp.getClientProperty("rco.preserveColor") == null) {
//				jcomp.setBackground(null);
//				jcomp.setForeground(null);
//			}
//		}
//
//		if (comp instanceof javax.swing.JTable) {
//			javax.swing.JTable table = (javax.swing.JTable) comp;
//			javax.swing.table.TableModel model = table.getModel();
//			if (model instanceof javax.swing.table.AbstractTableModel) {
//				((javax.swing.table.AbstractTableModel) model).fireTableDataChanged();
//			}
//		}
//
//		if (comp instanceof java.awt.Container) {
//			for (java.awt.Component child : ((java.awt.Container) comp).getComponents()) {
//				resetComponentThemeColors(child);
//			}
//		}
//	} // }}}

	// {{{ cancel()
	public void cancel()
	{
		GUIUtilities.saveGeometry(this, getName());

		dispose();
	} // }}}

	// {{{ TitleChanger class
	class TitleChanger implements TextListener
	{

		public void textValueChanged(TextEvent e)
		{
			setTitle(e.getSource().toString());
		}

	}

	// {{{ stateChanged()
	public void stateChanged(ChangeEvent e)
	{

		OptionPane op = (OptionPane) tabs.getSelectedComponent();
		shownPanes.add(op);
		jEdit.setIntegerProperty("optional.last.tab", tabs.getSelectedIndex());
		setTitle(op.getName());
	} // }}}

} // }}}
