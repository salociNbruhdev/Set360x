package app.x360pocket.desktop;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import javax.swing.plaf.metal.DefaultMetalTheme;
import javax.swing.plaf.metal.MetalLookAndFeel;

final class DesktopTheme {
    static final Color CANVAS = new Color(0x0C100D);
    static final Color PANEL = new Color(0x151C16);
    static final Color INSET = new Color(0x101611);
    static final Color CONTROL = new Color(0x242E25);
    static Color LINE = new Color(0x354338);
    static final Color TEXT = new Color(0xECF2E9);
    static Color MUTED = new Color(0xACBAAB);
    static final Color ACCENT = new Color(0xA9F52B);
    static final Color ACCENT_INK = new Color(0x17220D);
    static Color SELECTED = new Color(0x253820);

    private static FontUIResource BODY = new FontUIResource(Font.SANS_SERIF, Font.PLAIN, 13);
    private static FontUIResource STRONG = new FontUIResource(Font.SANS_SERIF, Font.BOLD, 13);

    private DesktopTheme() {}

    static void install() {
        var settings = java.util.prefs.Preferences.userRoot().node("app/x360pocket/desktop");
        int size = Math.max(13, Math.min(18, settings.getInt("text-size", 13)));
        BODY = new FontUIResource(Font.SANS_SERIF, Font.PLAIN, size);
        STRONG = new FontUIResource(Font.SANS_SERIF, Font.BOLD, size);
        boolean contrast = settings.getBoolean("higher-contrast", false);
        LINE = new Color(contrast ? 0x899C87 : 0x354338);
        MUTED = new Color(contrast ? 0xDFEDDD : 0xACBAAB);
        SELECTED = new Color(contrast ? 0x495F3E : 0x253820);
        MetalLookAndFeel.setCurrentTheme(new DefaultMetalTheme() {
            @Override public String getName() { return "Set360x"; }
            @Override protected ColorUIResource getPrimary1() { return ui(new Color(0x466640)); }
            @Override protected ColorUIResource getPrimary2() { return ui(SELECTED); }
            @Override protected ColorUIResource getPrimary3() { return ui(ACCENT); }
            @Override protected ColorUIResource getSecondary1() { return ui(LINE); }
            @Override protected ColorUIResource getSecondary2() { return ui(MUTED); }
            @Override protected ColorUIResource getSecondary3() { return ui(PANEL); }
            @Override protected ColorUIResource getBlack() { return ui(TEXT); }
            @Override protected ColorUIResource getWhite() { return ui(INSET); }
            @Override public ColorUIResource getFocusColor() { return ui(ACCENT); }
            @Override public FontUIResource getControlTextFont() { return BODY; }
            @Override public FontUIResource getSystemTextFont() { return BODY; }
            @Override public FontUIResource getUserTextFont() { return BODY; }
            @Override public FontUIResource getMenuTextFont() { return BODY; }
            @Override public FontUIResource getWindowTitleFont() { return STRONG; }
            @Override public FontUIResource getSubTextFont() { return BODY; }
        });
        try {
            UIManager.setLookAndFeel(new MetalLookAndFeel());
        } catch (UnsupportedLookAndFeelException e) {
            throw new IllegalStateException("Tema do Set360x indisponível", e);
        }

        for (String kind : List.of("TextField", "PasswordField", "TextArea", "List", "Table")) {
            UIManager.put(kind + ".background", ui(INSET));
            UIManager.put(kind + ".foreground", ui(TEXT));
            UIManager.put(kind + ".selectionBackground", ui(SELECTED));
            UIManager.put(kind + ".selectionForeground", ui(TEXT));
        }
        for (String kind : List.of("TextField", "PasswordField", "TextArea")) {
            UIManager.put(kind + ".caretForeground", ui(ACCENT));
        }
        UIManager.put("Button.background", ui(CONTROL));
        UIManager.put("Button.select", ui(SELECTED));
        UIManager.put("ComboBox.background", ui(INSET));
        UIManager.put("ComboBox.foreground", ui(TEXT));
        UIManager.put("ComboBox.selectionBackground", ui(SELECTED));
        UIManager.put("ComboBox.selectionForeground", ui(TEXT));
        UIManager.put("Table.gridColor", ui(LINE));
        UIManager.put("TableHeader.background", ui(CONTROL));
        UIManager.put("TableHeader.foreground", ui(TEXT));
        UIManager.put("TableHeader.font", STRONG);
        UIManager.put("TableHeader.cellBorder", new EmptyBorder(7, 10, 7, 10));
        UIManager.put("Viewport.background", ui(INSET));
        UIManager.put("ScrollPane.border", BorderFactory.createLineBorder(LINE));
        UIManager.put("ScrollBar.background", ui(INSET));
        UIManager.put("ProgressBar.foreground", ui(ACCENT));
        UIManager.put("ProgressBar.background", ui(CONTROL));
        UIManager.put("TabbedPane.font", STRONG);
    }

    private static ColorUIResource ui(Color color) { return new ColorUIResource(color); }

    static JPanel card(LayoutManager layout, Color fill, int radius) {
        JPanel panel = new JPanel(layout) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics g) {
                Graphics2D brush = smooth(g);
                rounded(brush, 0, 0, getWidth(), getHeight(), radius, fill, LINE);
                brush.dispose();
            }
        };
        panel.setOpaque(false);
        return panel;
    }

    static void fieldStyle(JTextField field) {
        Border padding = new EmptyBorder(8, 10, 8, 10);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), padding));
        field.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent event) {
                field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ACCENT), padding));
            }
            @Override public void focusLost(java.awt.event.FocusEvent event) {
                field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), padding));
            }
        });
    }

    static JButton action(String title, boolean primary, Runnable handler) {
        JButton button = new JButton(title) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics g) {
                Graphics2D brush = smooth(g);
                ButtonModel state = getModel();
                Color fill = primary && isEnabled() ? ACCENT : CONTROL;
                if (isEnabled() && state.isPressed()) fill = fill.darker();
                else if (isEnabled() && state.isRollover()) fill = primary ? new Color(0xC6FF68) : SELECTED;
                Color outline = hasFocus() ? (primary ? TEXT : ACCENT) : primary ? fill : LINE;
                rounded(brush, 0, 0, getWidth(), getHeight(), 9, fill, outline);
                brush.dispose();
                super.paintComponent(g);
            }
        };
        button.setForeground(primary ? ACCENT_INK : TEXT);
        button.setFont(STRONG);
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setBorder(new EmptyBorder(8, 12, 8, 12));
        button.addActionListener(event -> handler.run());
        return button;
    }

    static JPanel masthead(JFrame frame) {
        JPanel top = new JPanel(new BorderLayout(15, 0)) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics g) {
                Graphics2D brush = smooth(g);
                int w = getWidth();
                int h = getHeight();
                brush.setPaint(new GradientPaint(0, h, new Color(0x182219), w, 0, new Color(0x23361D)));
                brush.fillRoundRect(0, 0, w - 1, h - 1, 16, 16);
                brush.setClip(2, 2, w - 4, h - 4);
                brush.setStroke(new BasicStroke(1.3f));
                brush.setColor(new Color(0x4F7935));
                for (int i = 0; i < 5; i++) {
                    int x = w - 425 + i * 34;
                    int y = 14 + i * 15;
                    Path2D trace = new Path2D.Double();
                    trace.moveTo(x, h - 15);
                    trace.lineTo(x + 62, y);
                    trace.lineTo(w - 31, y);
                    brush.draw(trace);
                    brush.fillOval(w - 31, y - 2, 4, 4);
                }
                brush.setClip(null);
                brush.setColor(LINE);
                brush.drawRoundRect(0, 0, w - 1, h - 1, 16, 16);
                brush.dispose();
            }
        };
        top.setOpaque(false);
        top.setBorder(new EmptyBorder(15, 18, 15, 20));
        BufferedImage logo = logo();
        if (logo != null) {
            List<Image> icons = new ArrayList<>();
            for (int size : new int[]{16, 32, 48, 64, 128, 256}) icons.add(scale(logo, size));
            frame.setIconImages(icons);
            JLabel emblem = new JLabel(new ImageIcon(scale(logo, 67)));
            emblem.getAccessibleContext().setAccessibleName("Logo Set360x");
            top.add(emblem, BorderLayout.WEST);
        }

        JPanel brand = new JPanel();
        brand.setLayout(new BoxLayout(brand, BoxLayout.Y_AXIS));
        brand.setOpaque(false);
        JLabel title = new JLabel("<html>Set<span style='color:#A9F52B'>360x</span></html>");
        title.setFont(BODY.deriveFont(Font.BOLD, 34f));
        title.setForeground(TEXT);
        JLabel subtitle = new JLabel("Ferramentas para Xbox 360");
        subtitle.setForeground(MUTED);
        brand.add(Box.createVerticalGlue());
        brand.add(title);
        brand.add(Box.createVerticalStrut(2));
        brand.add(subtitle);
        brand.add(Box.createVerticalGlue());
        top.add(brand);
        return top;
    }

    private static BufferedImage logo() {
        try (InputStream image = DesktopTheme.class.getResourceAsStream("set360x.png")) {
            return image == null ? null : ImageIO.read(image);
        } catch (IOException e) {
            System.err.println("Logo Set360x indisponível: " + e.getMessage());
            return null;
        }
    }

    private static Image scale(BufferedImage image, int size) {
        return image.getScaledInstance(size, size, Image.SCALE_SMOOTH);
    }

    static Icon dot() {
        return new Icon() {
            @Override public int getIconWidth() { return 8; }
            @Override public int getIconHeight() { return 8; }
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D brush = smooth(g);
                brush.setColor(ACCENT);
                brush.fillOval(x, y, 8, 8);
                brush.dispose();
            }
        };
    }

    static JTabbedPane navigation() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.LEFT);
        tabs.setOpaque(false);
        tabs.setForeground(TEXT);
        tabs.setUI(new NavigationUI());
        return tabs;
    }

    enum TabIcon implements Icon {
        DISC, NETWORK, STACK, FOLDER, CLOCK;

        @Override public int getIconWidth() { return 18; }
        @Override public int getIconHeight() { return 18; }

        @Override public void paintIcon(Component component, Graphics g, int x, int y) {
            Graphics2D brush = smooth(g);
            brush.translate(x, y);
            brush.setColor(g.getColor());
            brush.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (this) {
                case DISC -> {
                    brush.drawOval(2, 2, 14, 14);
                    brush.drawOval(7, 7, 4, 4);
                    brush.drawLine(12, 6, 14, 4);
                }
                case NETWORK -> {
                    brush.drawArc(1, 3, 16, 12, 38, 104);
                    brush.drawArc(4, 7, 10, 8, 40, 100);
                    brush.fillOval(8, 12, 3, 3);
                }
                case STACK -> {
                    brush.drawPolygon(new int[]{1, 9, 17, 9}, new int[]{6, 2, 6, 10}, 4);
                    brush.drawPolyline(new int[]{2, 9, 16}, new int[]{10, 14, 10}, 3);
                    brush.drawPolyline(new int[]{2, 9, 16}, new int[]{13, 17, 13}, 3);
                }
                case FOLDER -> brush.drawPolygon(new int[]{1, 6, 8, 17, 17, 1}, new int[]{4, 4, 6, 6, 15, 15}, 6);
                case CLOCK -> {
                    brush.drawOval(2, 2, 14, 14);
                    brush.drawPolyline(new int[]{9, 9, 12}, new int[]{5, 9, 11}, 3);
                }
            }
            brush.dispose();
        }
    }

    private static final class NavigationUI extends BasicTabbedPaneUI {
        @Override protected void installDefaults() {
            super.installDefaults();
            tabInsets = new Insets(0, 0, 0, 0);
            tabAreaInsets = new Insets(10, 8, 8, 8);
            selectedTabPadInsets = new Insets(0, 0, 0, 0);
        }

        @Override protected int calculateTabWidth(int placement, int index, FontMetrics metrics) { return 156; }
        @Override protected int calculateTabHeight(int placement, int index, int fontHeight) { return 48; }
        @Override protected Insets getContentBorderInsets(int placement) { return new Insets(0, 14, 0, 0); }
        @Override protected void paintContentBorder(Graphics g, int placement, int selected) {}
        @Override protected void paintTabBorder(Graphics g, int placement, int index, int x, int y,
                int w, int h, boolean selected) {}

        @Override protected void paintTabArea(Graphics g, int placement, int selected) {
            Graphics2D brush = smooth(g);
            int width = calculateTabAreaWidth(placement, runCount, maxTabWidth);
            rounded(brush, 0, 0, width, tabPane.getHeight(), 14, PANEL, LINE);
            brush.dispose();
            super.paintTabArea(g, placement, selected);
        }

        @Override protected void paintTabBackground(Graphics g, int placement, int index, int x, int y,
                int w, int h, boolean selected) {
            if (!selected && index != getRolloverTab()) return;
            Graphics2D brush = smooth(g);
            Color edge = selected ? (tabPane.hasFocus() ? ACCENT : new Color(0x4D6A38)) : LINE;
            rounded(brush, x, y + 2, w, h - 4, 9, selected ? SELECTED : CONTROL, edge);
            if (selected) {
                brush.setColor(ACCENT);
                brush.fillRoundRect(x + 1, y + 12, 3, h - 24, 3, 3);
            }
            brush.dispose();
        }

        @Override protected void setRolloverTab(int index) {
            int previous = getRolloverTab();
            super.setRolloverTab(index);
            if (index != previous) tabPane.repaint();
        }

        @Override protected void layoutLabel(int placement, FontMetrics metrics, int index, String title,
                Icon icon, Rectangle tab, Rectangle indicator, Rectangle text, boolean selected) {
            super.layoutLabel(placement, metrics, index, title, icon, tab, indicator, text, selected);
            indicator.x = tab.x + 15;
            text.x = tab.x + 43;
        }

        @Override protected void paintIcon(Graphics g, int placement, int index, Icon icon, Rectangle bounds,
                boolean selected) {
            g.setColor(selected ? ACCENT : MUTED);
            super.paintIcon(g, placement, index, icon, bounds, selected);
        }

        @Override protected void paintText(Graphics g, int placement, Font font, FontMetrics metrics, int index,
                String title, Rectangle bounds, boolean selected) {
            g.setFont(font);
            g.setColor(selected ? ACCENT : TEXT);
            BasicGraphicsUtils.drawStringUnderlineCharAt(g, title, tabPane.getDisplayedMnemonicIndexAt(index),
                    bounds.x, bounds.y + metrics.getAscent());
        }

        @Override protected void paintFocusIndicator(Graphics g, int placement, Rectangle[] tabs, int index,
                Rectangle icon, Rectangle text, boolean selected) {}
    }

    private static Graphics2D smooth(Graphics g) {
        Graphics2D brush = (Graphics2D) g.create();
        brush.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return brush;
    }

    private static void rounded(Graphics2D g, int x, int y, int w, int h, int radius, Color fill, Color edge) {
        g.setColor(fill);
        g.fillRoundRect(x, y, w - 1, h - 1, radius, radius);
        g.setColor(edge);
        g.drawRoundRect(x, y, w - 1, h - 1, radius, radius);
    }
}
