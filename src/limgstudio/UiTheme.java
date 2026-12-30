package limgstudio;

import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;

/**
 * Shared Windows 7 Aero-inspired visual theme for LIMG Studio.
 * Java 8 compatible, no external dependencies.
 */
public final class UiTheme {
    private UiTheme() {}

    public static final Color BG_TOP = new Color(238, 245, 252);
    public static final Color BG = new Color(219, 232, 246);
    public static final Color BG_BOTTOM = new Color(199, 216, 234);
    public static final Color SURFACE = new Color(243, 247, 251);
    public static final Color PANEL = new Color(232, 239, 247);
    public static final Color CARD = new Color(251, 253, 255);
    public static final Color LINE = new Color(142, 166, 191);
    public static final Color LINE2 = new Color(184, 201, 218);
    public static final Color TEXT = new Color(31, 45, 58);
    public static final Color MUTED = new Color(79, 100, 120);
    public static final Color BLUE = new Color(47, 111, 179);
    public static final Color BLUE_DARK = new Color(31, 94, 165);
    public static final Color GREEN = new Color(94, 168, 74);
    public static final Color GREEN_DARK = new Color(76, 145, 58);
    public static final Color AMBER_BG = new Color(255, 251, 230);
    public static final Color AMBER_LINE = new Color(234, 223, 154);
    public static final Color AMBER_TEXT = new Color(90, 83, 48);

    public static final Font FONT = new Font("Segoe UI", Font.PLAIN, 12);
    public static final Font FONT_BOLD = new Font("Segoe UI", Font.BOLD, 12);
    public static final Font FONT_TITLE = new Font("Segoe UI", Font.BOLD, 26);
    public static final Font FONT_H2 = new Font("Segoe UI", Font.BOLD, 18);

    public enum Style { STANDARD, PRIMARY, SUCCESS, SUBTLE, DANGER, GLASS }

    public static void init() {
        try {
            UIManager.setLookAndFeel("com.sun.java.swing.plaf.nimbus.NimbusLookAndFeel");
        } catch (Exception ignored) {
            try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
            catch (Exception ignored2) {}
        }
        UIManager.put("Button.font", FONT);
        UIManager.put("ComboBox.font", FONT);
        UIManager.put("CheckBox.font", FONT);
        UIManager.put("Label.font", FONT);
        UIManager.put("TextField.font", FONT);
        UIManager.put("List.font", FONT);
        UIManager.put("Table.font", FONT);
        UIManager.put("ProgressBar.font", FONT);
        UIManager.put("nimbusBase", BLUE);
        UIManager.put("nimbusBlueGrey", new Color(215, 228, 242));
        UIManager.put("control", SURFACE);
        UIManager.put("text", TEXT);
        UIManager.put("nimbusSelectionBackground", new Color(94, 155, 222));
    }

    public static JPanel aeroStrip() {
        return new JPanel() {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                int w = getWidth(), h = getHeight();
                g.setPaint(new LinearGradientPaint(0, 0, 0, h,
                        new float[]{0f, .45f, .55f, 1f},
                        new Color[]{new Color(110, 167, 223), new Color(58, 127, 196),
                                new Color(42, 109, 180), new Color(90, 149, 208)}));
                g.fillRect(0, 0, w, h);
                g.setColor(new Color(255, 255, 255, 90));
                g.drawLine(0, 0, w, 0);
                g.setColor(new Color(42, 95, 150));
                g.drawLine(0, h - 1, w, h - 1);
                g.dispose();
            }
        };
    }

    public static JPanel lightToolbar() {
        JPanel p = new JPanel() {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setPaint(new LinearGradientPaint(0, 0, 0, getHeight(),
                        new float[]{0f, 1f}, new Color[]{new Color(250, 253, 255), new Color(231, 239, 248)}));
                g.fillRect(0, 0, getWidth(), getHeight());
                g.dispose();
            }
        };
        p.setBorder(new MatteBorder(0, 0, 1, 0, LINE2));
        return p;
    }

    public static AeroButton btn(String text, Style style) {
        return new AeroButton(text, style);
    }

    public static AeroButton btn(String text) { return btn(text, Style.STANDARD); }

    public static AeroButton btn(String text, Style style, int minWidth) {
        AeroButton b = new AeroButton(text, style);
        b.setPreferredSize(new Dimension(minWidth, 28));
        return b;
    }

    public static final class AeroButton extends JButton {
        private final Style style;
        private boolean active = false;

        AeroButton(String text, Style style) {
            super(text);
            this.style = style;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setMargin(new Insets(6, 12, 6, 12));
            if (style == Style.PRIMARY || style == Style.SUCCESS || style == Style.GLASS) {
                setForeground(Color.WHITE);
                setFont(style == Style.GLASS ? FONT : FONT_BOLD);
            } else if (style == Style.DANGER) {
                setForeground(new Color(150, 40, 40));
                setFont(FONT);
            } else {
                setForeground(new Color(24, 50, 74));
                setFont(FONT);
            }
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { repaint(); }
                @Override public void mouseExited(MouseEvent e) { repaint(); }
            });
        }

        public void setActive(boolean active) {
            this.active = active;
            setForeground(active || style == Style.PRIMARY || style == Style.SUCCESS || style == Style.GLASS
                    ? Color.WHITE : (style == Style.DANGER ? new Color(150, 40, 40) : new Color(24, 50, 74)));
            setFont(active || style == Style.PRIMARY || style == Style.SUCCESS ? FONT_BOLD : FONT);
            repaint();
        }

        public boolean isActive() { return active; }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            if (d.width < 56) d.width = 56;
            if (d.height < 28) d.height = 28;
            return d;
        }

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            if (isEnabled()) {
                boolean over = getModel().isRollover() || getModel().isArmed();
                boolean pressed = getModel().isPressed();
                Color top, bot, border;
                if (active) {
                    top = over ? new Color(96, 172, 240) : new Color(70, 142, 216);
                    bot = over ? new Color(45, 116, 192) : new Color(35, 100, 174);
                    border = new Color(28, 80, 140);
                } else switch (style) {
                    case PRIMARY:
                        top = pressed ? new Color(39, 102, 168) : (over ? new Color(96, 172, 240) : new Color(78, 149, 220));
                        bot = pressed ? new Color(29, 82, 142) : (over ? new Color(45, 116, 192) : new Color(39, 105, 179));
                        border = new Color(32, 86, 145);
                        break;
                    case SUCCESS:
                        top = pressed ? new Color(74, 138, 56) : (over ? new Color(154, 216, 134) : new Color(143, 208, 122));
                        bot = pressed ? new Color(62, 120, 48) : (over ? new Color(94, 168, 74) : new Color(94, 168, 74));
                        border = new Color(79, 141, 63);
                        break;
                    case DANGER:
                        top = over ? new Color(255, 232, 232) : new Color(255, 245, 245);
                        bot = over ? new Color(250, 210, 210) : new Color(248, 228, 228);
                        border = new Color(214, 160, 160);
                        break;
                    case SUBTLE:
                        top = over ? new Color(222, 238, 255) : new Color(243, 247, 251);
                        bot = over ? new Color(205, 228, 250) : new Color(236, 243, 250);
                        border = over ? new Color(140, 180, 222) : new Color(200, 213, 227);
                        break;
                    case GLASS:
                        top = pressed ? new Color(20, 70, 125, 150)
                                : (over ? new Color(255, 255, 255, 105) : new Color(255, 255, 255, 55));
                        bot = pressed ? new Color(16, 60, 112, 170)
                                : (over ? new Color(210, 233, 255, 90) : new Color(185, 218, 250, 45));
                        border = over ? new Color(255, 255, 255, 190) : new Color(255, 255, 255, 115);
                        break;
                    default:
                        top = pressed ? new Color(216, 229, 242) : (over ? new Color(255, 255, 255) : new Color(251, 253, 255));
                        bot = pressed ? new Color(203, 220, 238) : (over ? new Color(226, 239, 251) : new Color(223, 234, 245));
                        border = over ? new Color(112, 152, 196) : new Color(127, 151, 175);
                }
                paintRoundRect(g, 1, 1, w - 2, h - 2, 6, top, bot, border);
                g.setColor(new Color(255, 255, 255,
                        style == Style.PRIMARY || style == Style.SUCCESS || style == Style.GLASS ? 100 : 190));
                g.drawLine(5, 2, w - 5, 2);
            } else {
                if (style == Style.GLASS) {
                    paintRoundRect(g, 1, 1, w - 2, h - 2, 6,
                            new Color(210, 220, 232, 70), new Color(190, 205, 220, 70), new Color(255, 255, 255, 70));
                } else {
                    paintRoundRect(g, 1, 1, w - 2, h - 2, 6,
                            new Color(238, 242, 246), new Color(230, 235, 241), new Color(200, 208, 218));
                }
            }
            g.dispose();
            if (style == Style.GLASS && isEnabled()) {
                g0.setColor(new Color(0, 40, 80, 90));
                g0.setFont(getFont());
                FontMetrics fm = g0.getFontMetrics();
                Insets in = getInsets();
                int tx = in.left + (w - in.left - in.right - fm.stringWidth(getText())) / 2;
                int ty = h / 2 + fm.getAscent() / 2 - fm.getHeight() / 2 + 2;
                g0.drawString(getText(), tx + 1, ty + 1);
            }
            super.paintComponent(g0);
        }
    }

    static void paintCard(Graphics2D g, int x, int y, int w, int h, int arc,
                          Color bg, Color border, boolean strong) {
        if (w <= 0 || h <= 0) return;
        Shape shadow = new RoundRectangle2D.Float(x + 1.5f, y + 2.5f, w - 1, h - 1, arc, arc);
        g.setColor(new Color(30, 60, 90, strong ? 32 : 16));
        g.fill(shadow);
        Shape s = new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, arc, arc);
        g.setColor(bg);
        g.fill(s);
        if (strong) g.setStroke(new BasicStroke(1.6f));
        g.setColor(border);
        g.draw(s);
        if (strong) g.setStroke(new BasicStroke(1f));
    }

    private static void paintRoundRect(Graphics2D g, int x, int y, int w, int h, int arc,
                                       Color top, Color bot, Color border) {
        if (w <= 0 || h <= 0) return;
        Shape shape = new RoundRectangle2D.Float(x, y, w, h, arc, arc);
        g.setPaint(new LinearGradientPaint(x, y, x, y + h, new float[]{0f, 1f}, new Color[]{top, bot}));
        g.fill(shape);
        g.setColor(border);
        g.draw(shape);
    }

    public static JPanel card(Color bg, Color border) {
        return new RoundPanel(bg, border, 8);
    }

    public static JPanel card() { return card(CARD, LINE2); }

    public static final class RoundPanel extends JPanel {
        private final Color bg, border;
        private final int arc;
        public RoundPanel(Color bg, Color border, int arc) {
            this.bg = bg; this.border = border; this.arc = arc;
            setOpaque(false);
        }
        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            paintCard(g, 0, 0, getWidth(), getHeight(), arc, bg, border, false);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    public static JLabel section(String text) {
        JLabel l = new JLabel(text);
        l.setFont(new Font("Segoe UI", Font.BOLD, 13));
        l.setForeground(new Color(45, 70, 110));
        l.setAlignmentX(0);
        return l;
    }

    public static JLabel muted(String text) {
        JLabel l = new JLabel(text);
        l.setFont(FONT);
        l.setForeground(MUTED);
        return l;
    }

    public static JLabel badge(String text, Color bg, Color fg) {
        JLabel l = new JLabel(text) {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Shape s = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1, getHeight() - 1, 9, 9);
                g.setColor(bg);
                g.fill(s);
                g.setColor(new Color(bg.getRed(), bg.getGreen(), bg.getBlue(), 90));
                g.draw(s);
                g.dispose();
                super.paintComponent(g0);
            }
        };
        l.setForeground(fg);
        l.setFont(new Font("Segoe UI", Font.BOLD, 11));
        l.setBorder(new EmptyBorder(2, 9, 2, 9));
        l.setOpaque(false);
        return l;
    }

    public static JLabel blueBadge(String text) { return badge(text, new Color(222, 238, 255), BLUE_DARK); }
    public static JLabel greenBadge(String text) { return badge(text, new Color(224, 246, 218), GREEN_DARK); }

    public static JComponent note(String html) {
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.setBorder(new CompoundBorder(new LineBorder(AMBER_LINE), new EmptyBorder(9, 11, 9, 11)));
        JLabel l = new JLabel("<html><div style='color:#5a5330;line-height:1.45'>" + html + "</div></html>");
        l.setFont(FONT);
        l.setVerticalAlignment(SwingConstants.TOP);
        p.add(l, BorderLayout.CENTER);
        return p;
    }

    public static JScrollPane scroll(JComponent view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(null);
        sp.getViewport().setBackground(CARD);
        return sp;
    }

    public static void styleCombo(JComboBox<?> cb) {
        cb.setFont(FONT);
        cb.setBackground(Color.WHITE);
        cb.setForeground(TEXT);
        cb.setFocusable(false);
    }

    public static void styleCheck(JCheckBox cb) {
        cb.setFont(FONT);
        cb.setForeground(TEXT);
        cb.setOpaque(false);
        cb.setFocusPainted(false);
    }

    public static void styleProgress(JProgressBar pb) {
        pb.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        pb.setForeground(new Color(58, 127, 196));
        pb.setBackground(new Color(223, 234, 245));
        pb.setBorderPainted(false);
        pb.setStringPainted(true);
    }

    public static Border fieldBorder() {
        return new CompoundBorder(new LineBorder(LINE2), new EmptyBorder(4, 7, 4, 7));
    }

    public static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    public static Icon drawFolderIcon(int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double s = size / 48.0;
                g.translate(x, y);
                g.scale(s, s);
                g.setColor(new Color(232, 176, 66));
                g.fillRoundRect(4, 12, 40, 30, 5, 5);
                g.setColor(new Color(255, 210, 105));
                g.fillRoundRect(4, 10, 18, 8, 4, 4);
                g.fillRoundRect(4, 14, 40, 28, 5, 5);
                g.setColor(new Color(205, 145, 40));
                g.drawRoundRect(4, 14, 40, 28, 5, 5);
                g.setColor(new Color(255, 232, 165, 170));
                g.fillRect(8, 18, 32, 4);
                g.dispose();
            }
        };
    }

    public static Icon drawGalleryIcon(int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double s = size / 96.0;
                g.translate(x, y);
                g.scale(s, s);
                g.setColor(new Color(245, 248, 252));
                g.fillRoundRect(6, 16, 36, 30, 4, 4);
                g.fillRoundRect(48, 16, 36, 30, 4, 4);
                g.fillRoundRect(6, 52, 36, 30, 4, 4);
                g.fillRoundRect(48, 52, 36, 30, 4, 4);
                g.setColor(new Color(140, 160, 190));
                g.drawRoundRect(6, 16, 36, 30, 4, 4);
                g.drawRoundRect(48, 16, 36, 30, 4, 4);
                g.drawRoundRect(6, 52, 36, 30, 4, 4);
                g.drawRoundRect(48, 52, 36, 30, 4, 4);
                g.setColor(new Color(120, 170, 120)); g.fillOval(12, 26, 10, 10); g.fillRect(10, 36, 28, 6);
                g.setColor(new Color(120, 150, 210)); g.fillOval(54, 26, 10, 10); g.fillRect(52, 36, 28, 6);
                g.setColor(new Color(210, 150, 120)); g.fillOval(12, 62, 10, 10); g.fillRect(10, 72, 28, 6);
                g.setColor(new Color(170, 130, 200)); g.fillOval(54, 62, 10, 10); g.fillRect(52, 72, 28, 6);
                g.dispose();
            }
        };
    }

    public static Icon drawGearIcon(int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double s = size / 96.0;
                g.translate(x, y);
                g.scale(s, s);
                g.setColor(new Color(120, 140, 165));
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * 2 * i / 8;
                    int cx = 48 + (int) (Math.cos(a) * 22);
                    int cy = 48 + (int) (Math.sin(a) * 22);
                    g.fillRoundRect(cx - 8, cy - 8, 16, 16, 4, 4);
                }
                g.fillOval(26, 26, 44, 44);
                g.setColor(new Color(236, 240, 245));
                g.fillOval(38, 38, 20, 20);
                g.setColor(new Color(90, 140, 200));
                g.fillRoundRect(52, 58, 28, 22, 6, 6);
                g.setColor(Color.WHITE);
                g.setFont(new Font("Segoe UI", Font.BOLD, 14));
                g.drawString("L", 61, 74);
                g.dispose();
            }
        };
    }

    public static Icon drawSearchIcon(int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double s = size / 96.0;
                g.translate(x, y);
                g.scale(s, s);
                g.setColor(new Color(245, 248, 252));
                g.fillRoundRect(10, 8, 58, 72, 8, 8);
                g.setColor(new Color(140, 160, 190));
                g.drawRoundRect(10, 8, 58, 72, 8, 8);
                g.setColor(new Color(90, 140, 200));
                g.fillRect(18, 20, 30, 4);
                g.fillRect(18, 30, 22, 4);
                g.fillRect(18, 40, 26, 4);
                g.setStroke(new BasicStroke(6f));
                g.setColor(new Color(70, 110, 160));
                g.drawOval(38, 38, 34, 34);
                g.drawLine(67, 67, 84, 84);
                g.dispose();
            }
        };
    }
}
