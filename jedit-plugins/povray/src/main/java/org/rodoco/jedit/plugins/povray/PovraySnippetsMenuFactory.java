package org.rodoco.jedit.plugins.povray;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JSeparator;
import javax.swing.SwingUtilities;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;

import org.gjt.sp.jedit.View;
import org.gjt.sp.jedit.jEdit;
import org.gjt.sp.jedit.buffer.JEditBuffer;
import org.gjt.sp.jedit.textarea.JEditTextArea;
import org.gjt.sp.util.Log;
import org.rodoco.jedit.plugins.povray.completion.PovraySnippets;
import org.rodoco.jedit.plugins.povray.completion.PovraySnippets.SnippetEntry;

public final class PovraySnippetsMenuFactory {

	public static final String MENU_NAME = "povray-snippets-menu";
	private static final String SYNC_LISTENER_PROP = "povray.snippets.sync.installed";
	private static final String SUBMENU_SYNC_LISTENER_PROP = "povray.snippets.submenu.sync.installed";
	private static final String SORT_KEY_PROP = "povray.sort.key";
	private static final Pattern TWO_CHAR_PREFIX_PATTERN = Pattern.compile("^([0-9A-Za-z]{2})\\s*-+\\s*(.*)$");

	private PovraySnippetsMenuFactory() {
	}

	public static JMenu buildSnippetsMenu(View view) {
		JMenu rootMenu = new JMenu("Snippets");
		rootMenu.setName(MENU_NAME);

		List<SnippetEntry> entries = PovraySnippets.getAllEntries();
		if (entries == null || entries.isEmpty()) {
			JMenuItem emptyItem = new JMenuItem("(Aucun snippet)");
			emptyItem.setEnabled(false);
			rootMenu.add(emptyItem);
			return rootMenu;
		}

		List<SnippetEntry> prepared = new ArrayList<>();
		for (SnippetEntry entry : entries) {
			if (entry == null || isImageAsset(entry)) {
				continue;
			}
			prepared.add(entry);
		}

		prepared.sort(Comparator
				.comparing((SnippetEntry e) -> buildCategorySortKey(e.getCategory()), String.CASE_INSENSITIVE_ORDER)
				.thenComparing((SnippetEntry e) -> extractEntrySortKey(e), String.CASE_INSENSITIVE_ORDER));

		Map<String, JMenu> submenuCache = new LinkedHashMap<>();
		List<JMenu> topLevelMenus = new ArrayList<>();
		Map<JMenu, List<JMenu>> childMenusByParent = new LinkedHashMap<>();
		int addedCount = 0;

		for (SnippetEntry entry : prepared) {
			String cleanCategory = normalizeCategoryPath(entry.getCategory());
			JMenu parent = getOrCreateSubMenu(rootMenu, submenuCache, topLevelMenus, childMenusByParent, cleanCategory);

			if (isSeparatorEntry(entry)) {
				addCleanSeparator(parent);
				continue;
			}

			String label = formatLabel(entry.getLabel());
			JMenuItem item = new JMenuItem(label);
			item.addActionListener(e -> insertSnippet(view, entry.getContent()));
			parent.add(item);
			addedCount++;
		}

		sortMenusList(topLevelMenus);
		for (JMenu topMenu : topLevelMenus) {
			rootMenu.add(topMenu);
		}

		for (Map.Entry<JMenu, List<JMenu>> mapEntry : childMenusByParent.entrySet()) {
			JMenu parentMenu = mapEntry.getKey();
			List<JMenu> children = mapEntry.getValue();
			sortMenusList(children);
			for (JMenu child : children) {
				parentMenu.add(child);
			}
		}

		Log.log(Log.DEBUG, PovraySnippetsMenuFactory.class,
				"buildSnippetsMenu: " + addedCount + " snippets, " + submenuCache.size() + " submenus");
		return rootMenu;
	}

	private static void sortMenusList(List<JMenu> menus) {
		if (menus == null || menus.size() <= 1) {
			return;
		}
		menus.sort(Comparator.comparing(menu -> {
			Object sortKey = menu.getClientProperty(SORT_KEY_PROP);
			return sortKey != null ? sortKey.toString() : "";
		}, String.CASE_INSENSITIVE_ORDER));
	}

	private static String buildCategorySortKey(String rawCategory) {
		String normalized = normalizeCategoryPath(rawCategory);
		if (normalized.isBlank()) {
			return "";
		}
		String[] parts = normalized.split("/");
		StringBuilder sb = new StringBuilder();
		for (String part : parts) {
			String trimmed = part.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			if (sb.length() > 0) {
				sb.append('/');
			}
			sb.append(extractTwoCharSortKey(trimmed));
		}
		return sb.toString();
	}

	private static String extractTwoCharSortKey(String rawPart) {
		if (rawPart == null) {
			return "~";
		}
		String trimmed = rawPart.trim();
		Matcher matcher = TWO_CHAR_PREFIX_PATTERN.matcher(trimmed);
		if (matcher.matches()) {
			return matcher.group(1);
		}
		if (trimmed.length() >= 2 && Character.isLetterOrDigit(trimmed.charAt(0))
				&& Character.isLetterOrDigit(trimmed.charAt(1))) {
			return trimmed.substring(0, 2);
		}
		return "~" + trimmed;
	}

	private static String stripCategoryCodePrefix(String rawPart) {
		if (rawPart == null) {
			return "";
		}
		String trimmed = rawPart.trim();
		Matcher matcher = TWO_CHAR_PREFIX_PATTERN.matcher(trimmed);
		if (matcher.matches()) {
			String remainder = matcher.group(2).trim();
			return remainder.isBlank() ? trimmed : remainder;
		}
		String cleaned = trimmed.replaceFirst("^[0-9A-Za-z]{2}\\s*-+\\s*", "");
		return cleaned.isBlank() ? trimmed : cleaned;
	}

	private static String stripTxtExtension(String text) {
		if (text == null) {
			return "";
		}
		String trimmed = text.trim();
		if (trimmed.toLowerCase(Locale.ROOT).endsWith(".txt")) {
			return trimmed.substring(0, trimmed.length() - 4).trim();
		}
		return trimmed;
	}

	private static boolean isImageAsset(SnippetEntry entry) {
		String label = entry.getLabel();
		if (label == null) {
			return false;
		}
		String lower = label.trim().toLowerCase(Locale.ROOT);
		return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".gif")
				|| lower.endsWith(".bmp");
	}

	private static boolean isSeparatorEntry(SnippetEntry entry) {
		String cleanedLabel = stripCategoryCodePrefix(stripTxtExtension(safeString(entry.getLabel())));
		if (cleanedLabel.isEmpty() || cleanedLabel.matches("^[-=*_\\s]+$")) {
			return true;
		}
		String label = entry.getLabel();
		if (label != null) {
			String trimmed = label.trim();
			if ("-".equals(trimmed) || trimmed.matches("-{2,}")) {
				return true;
			}
		}
		if (label == null || label.isBlank()) {
			String content = entry.getContent();
			if (content != null) {
				String trimmedContent = content.trim();
				return "-".equals(trimmedContent) || trimmedContent.matches("-{2,}");
			}
			return true;
		}
		return false;
	}

	private static void addCleanSeparator(JMenu menu) {
		int count = menu.getMenuComponentCount();
		if (count == 0) {
			return;
		}
		Component last = menu.getMenuComponent(count - 1);
		if (last instanceof JSeparator) {
			return;
		}
		menu.addSeparator();
	}

	public static void attachToViewMenuBar(View view) {
		if (view == null) {
			return;
		}
		JMenuBar menuBar = view.getJMenuBar();
		if (menuBar == null) {
			return;
		}

		removeMenuNamed(menuBar, MENU_NAME);

		JMenu pluginsMenu = findPluginsMenu(menuBar);
		if (pluginsMenu == null) {
			Log.log(Log.WARNING, PovraySnippetsMenuFactory.class, "attachToViewMenuBar: menu Plugins introuvable");
			return;
		}

		installPluginsMenuHook(pluginsMenu, view);

		JMenu povraySubMenu = findPovraySubMenu(pluginsMenu);
		if (povraySubMenu == null) {
			Log.log(Log.DEBUG, PovraySnippetsMenuFactory.class,
					"attachToViewMenuBar: sous-menu POV-Ray pas encore attaché à Plugins, attente ouverture");
			return;
		}

		installPovraySubMenuHook(povraySubMenu, view);
		injectIntoPovrayMenu(povraySubMenu, view);
	}

	public static void detachFromViewMenuBar(View view) {
		if (view == null) {
			return;
		}
		JMenuBar menuBar = view.getJMenuBar();
		if (menuBar == null) {
			return;
		}
		removeMenuNamed(menuBar, MENU_NAME);

		JMenu pluginsMenu = findPluginsMenu(menuBar);
		JMenu povraySubMenu = findPovraySubMenu(pluginsMenu);
		if (povraySubMenu != null) {
			removeMenuNamed(povraySubMenu.getPopupMenu(), MENU_NAME);
			povraySubMenu.revalidate();
			povraySubMenu.repaint();
		}
	}

	private static void installPluginsMenuHook(JMenu pluginsMenu, View view) {
		if (Boolean.TRUE.equals(pluginsMenu.getClientProperty(SYNC_LISTENER_PROP))) {
			return;
		}
		pluginsMenu.putClientProperty(SYNC_LISTENER_PROP, Boolean.TRUE);
		pluginsMenu.addMenuListener(new MenuListener() {
			@Override
			public void menuSelected(MenuEvent e) {
				SwingUtilities.invokeLater(() -> {
					JMenu sub = findPovraySubMenu(pluginsMenu);
					if (sub != null) {
						installPovraySubMenuHook(sub, view);
						injectIntoPovrayMenu(sub, view);
					}
				});
			}

			@Override
			public void menuDeselected(MenuEvent e) {
			}

			@Override
			public void menuCanceled(MenuEvent e) {
			}
		});
	}

	private static void installPovraySubMenuHook(JMenu povraySubMenu, View view) {
		if (Boolean.TRUE.equals(povraySubMenu.getClientProperty(SUBMENU_SYNC_LISTENER_PROP))) {
			return;
		}
		povraySubMenu.putClientProperty(SUBMENU_SYNC_LISTENER_PROP, Boolean.TRUE);
		povraySubMenu.addMenuListener(new MenuListener() {
			@Override
			public void menuSelected(MenuEvent e) {
				injectIntoPovrayMenu(povraySubMenu, view);
			}

			@Override
			public void menuDeselected(MenuEvent e) {
			}

			@Override
			public void menuCanceled(MenuEvent e) {
			}
		});
	}

	private static void injectIntoPovrayMenu(JMenu povraySubMenu, View view) {
		if (povraySubMenu == null) {
			return;
		}
		Container popup = povraySubMenu.getPopupMenu();
		if (containsMenuNamed(popup, MENU_NAME)) {
			return;
		}

		int insertIndex = findRenderItemIndex(popup);
		int maxIndex = povraySubMenu.getMenuComponentCount();
		if (insertIndex < 0) {
			insertIndex = 0;
		} else if (insertIndex > maxIndex) {
			insertIndex = maxIndex;
		}

		JMenu snippetsMenu = buildSnippetsMenu(view);
		povraySubMenu.insert(snippetsMenu, insertIndex);

		Log.log(Log.MESSAGE, PovraySnippetsMenuFactory.class,
				"injectIntoPovrayMenu: inséré 'Snippets' à l'index " + insertIndex + "/" + popup.getComponentCount());
	}

	private static boolean containsMenuNamed(Container container, String targetName) {
		if (container == null) {
			return false;
		}
		for (int i = 0; i < container.getComponentCount(); i++) {
			Component comp = container.getComponent(i);
			if (comp != null && targetName.equals(comp.getName())) {
				return true;
			}
		}
		return false;
	}

	private static int findRenderItemIndex(Container menuContainer) {
		int count = menuContainer.getComponentCount();
		for (int i = 0; i < count; i++) {
			Component comp = menuContainer.getComponent(i);
			if (comp instanceof JMenuItem item) {
				String text = item.getText();
				String action = item.getActionCommand();
				if ((text != null && text.toLowerCase(Locale.ROOT).contains("rendu"))
						|| (action != null && action.toLowerCase(Locale.ROOT).contains("render"))) {
					return i;
				}
			}
		}
		return 0;
	}

	private static JMenu findPluginsMenu(JMenuBar menuBar) {
		for (int i = 0; i < menuBar.getMenuCount(); i++) {
			JMenu menu = menuBar.getMenu(i);
			if (menu != null && "plugins".equalsIgnoreCase(menu.getName())) {
				return menu;
			}
		}
		for (int i = 0; i < menuBar.getMenuCount(); i++) {
			JMenu menu = menuBar.getMenu(i);
			if (menu != null && menu.getText() != null && menu.getText().equalsIgnoreCase("Plugins")) {
				return menu;
			}
		}
		return null;
	}

	private static JMenu findPovraySubMenu(JMenu pluginsMenu) {
		if (pluginsMenu == null) {
			return null;
		}
		String expectedLabel = jEdit.getProperty("plugin.org.rodoco.jedit.plugins.povray.PovrayPlugin.label");
		String expectedName = jEdit.getProperty("plugin.org.rodoco.jedit.plugins.povray.PovrayPlugin.name");

		int count = pluginsMenu.getMenuComponentCount();
		for (int i = 0; i < count; i++) {
			Component comp = pluginsMenu.getMenuComponent(i);
			if (comp instanceof JMenu subMenu) {
				String text = subMenu.getText();
				String name = subMenu.getName();
				if ("POV-Ray".equalsIgnoreCase(text)
						|| (text != null && text.toLowerCase(Locale.ROOT).contains("pov-ray"))
						|| (text != null && text.toLowerCase(Locale.ROOT).contains("povray"))
						|| (expectedLabel != null && expectedLabel.equals(text))
						|| (expectedName != null && expectedName.equals(text))
						|| (name != null && name.toLowerCase(Locale.ROOT).contains("povray"))) {
					return subMenu;
				}
			}
		}
		return null;
	}

	private static void removeMenuNamed(Container container, String targetName) {
		if (container == null) {
			return;
		}
		if (container instanceof JMenu menu) {
			removeMenuNamed(menu.getPopupMenu(), targetName);
		}
		for (int i = container.getComponentCount() - 1; i >= 0; i--) {
			Component comp = container.getComponent(i);
			if (comp != null && targetName.equals(comp.getName())) {
				container.remove(i);
			}
		}
	}

	public static void insertSnippet(View view, String rawContent) {
		if (view == null || rawContent == null || rawContent.isEmpty()) {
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

		String normalized = normalizeNewlines(rawContent);
		int caret = textArea.getCaretPosition();

		buffer.beginCompoundEdit();
		try {
			buffer.insert(caret, normalized);
			textArea.moveCaretPosition(caret + normalized.length());
		} finally {
			buffer.endCompoundEdit();
		}

		Container parent = textArea.getParent();
		if (parent != null) {
			textArea.requestFocusInWindow();
		}
	}

	private static String normalizeCategoryPath(String rawCategory) {
		if (rawCategory == null || rawCategory.isBlank()) {
			return "";
		}
		String path = rawCategory.trim().replace(" > ", "/").replace('\\', '/');
		while (path.startsWith("/")) {
			path = path.substring(1);
		}
		while (path.endsWith("/")) {
			path = path.substring(0, path.length() - 1);
		}
		if ("General".equalsIgnoreCase(path) || "Insert Menu".equalsIgnoreCase(path)) {
			return "";
		}
		if (path.toLowerCase(Locale.ROOT).startsWith("insert menu/")) {
			path = path.substring("insert menu/".length());
		}
		return path;
	}

	private static JMenu getOrCreateSubMenu(JMenu root, Map<String, JMenu> cache, List<JMenu> topLevelMenus,
			Map<JMenu, List<JMenu>> childMenusByParent, String categoryPath) {
		if (categoryPath == null || categoryPath.isBlank()) {
			return root;
		}
		String[] parts = categoryPath.split("/");
		StringBuilder keyBuilder = new StringBuilder();
		JMenu current = root;
		boolean isTopLevel = true;

		for (String part : parts) {
			String trimmed = part.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			if (keyBuilder.length() > 0) {
				keyBuilder.append('/');
			}
			keyBuilder.append(trimmed);
			String key = keyBuilder.toString();
			JMenu next = cache.get(key);
			if (next == null) {
				String menuTitle = stripCategoryCodePrefix(trimmed);
				next = new JMenu(menuTitle);
				next.putClientProperty(SORT_KEY_PROP, extractTwoCharSortKey(trimmed));
				if (isTopLevel) {
					topLevelMenus.add(next);
				} else {
					childMenusByParent.computeIfAbsent(current, k -> new ArrayList<>()).add(next);
				}
				cache.put(key, next);
			}
			current = next;
			isTopLevel = false;
		}
		return current;
	}

	private static String formatLabel(String rawLabel) {
		if (rawLabel == null || rawLabel.isBlank()) {
			return "(Sans nom)";
		}
		String withoutExt = stripTxtExtension(rawLabel);
		String cleaned = stripCategoryCodePrefix(withoutExt);
		return cleaned.isBlank() ? withoutExt : cleaned;
	}

	private static String extractEntrySortKey(SnippetEntry entry) {
		if (entry == null) {
			return "~";
		}
		String source = entry.getEntryName();
		if (source != null && !source.isBlank()) {
			String normalized = source.replace('\\', '/');
			int slash = normalized.lastIndexOf('/');
			String fileName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
			return extractTwoCharSortKey(stripTxtExtension(fileName));
		}
		return extractTwoCharSortKey(stripTxtExtension(safeString(entry.getLabel())));
	}

	private static String normalizeNewlines(String text) {
		return text.replace("\r\n", "\n").replace('\r', '\n');
	}

	private static String safeString(String s) {
		return s == null ? "" : s;
	}
}