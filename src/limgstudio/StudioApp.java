package limgstudio;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.Preferences;

public class StudioApp {
    final JFrame frame;
    final MainPanel panel;
    private File openedArgFile = null;

    public StudioApp(String[] args) {
        frame = new JFrame("LIMG Studio v3  •  v" + Updater.APP_VERSION);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(1020, 700));
        frame.setSize(1280, 840);
        frame.setLocationRelativeTo(null);
        setAppIcon(frame);
        panel = new MainPanel(frame);
        frame.setJMenuBar(panel.buildMenuBar());
        frame.setContentPane(panel);
        setupKeys();
        if (args != null && args.length > 0) {
            File f = new File(args[0]);
            if (f.exists() && f.getName().toLowerCase().endsWith(".limg")) {
                openedArgFile = f;
                panel.openLimgFile(f);
            }
        }
        Updater.checkAsync(frame, openedArgFile);
    }

    private void setupKeys() {
        InputMap im = panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = panel.getActionMap();
        bind(im, am, "control O", "open", () -> panel.openLimg());
        bind(im, am, "control I", "pick", () -> panel.chooseSourceImage());
        bind(im, am, "control G", "gallery", () -> panel.showGallery());
        bind(im, am, "control S", "save", () -> panel.saveLimg());
        bind(im, am, "control E", "export", () -> panel.exportPng());
        bind(im, am, "control ENTER", "start", () -> panel.startConversion());
        bind(im, am, "ESCAPE", "home", () -> panel.showHome());
        bind(im, am, "LEFT", "prev", () -> { if ("gallery".equals(panel.currentCard)) panel.stepGallerySelection(-1); else if ("viewer".equals(panel.currentCard)) panel.stepGallery(-1); });
        bind(im, am, "RIGHT", "next", () -> { if ("gallery".equals(panel.currentCard)) panel.stepGallerySelection(1); else if ("viewer".equals(panel.currentCard)) panel.stepGallery(1); });
        bind(im, am, "ENTER", "openSelected", () -> { if ("gallery".equals(panel.currentCard)) panel.openSelectedGalleryItem(); });
    }

    private void bind(InputMap im, ActionMap am, String key, String name, Runnable r) {
        im.put(KeyStroke.getKeyStroke(key), name);
        am.put(name, new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                Component fo = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
                if (fo instanceof JTextField || fo instanceof JTextArea) {
                    if (!"ESCAPE".equals(key)) return;
                }
                r.run();
            }
        });
    }

    public void show() { frame.setVisible(true); }

    private static void setAppIcon(JFrame frame) {
        try {
            java.net.URL url = StudioApp.class.getResource("/assets/limg-icon.png");
            if (url != null) { frame.setIconImage(ImageIO.read(url)); return; }
            File f = new File(MainPanel.appDirStatic(), "assets/limg-icon.png");
            if (f.exists()) frame.setIconImage(ImageIO.read(f));
        } catch (Exception ignored) {}
    }

    public static void main(String[] args) {
        if (args != null && args.length > 0 && "--setup".equals(args[0])) { Installer.openWizard(null); return; }
        if (args != null && args.length >= 2 && "--uninstall".equals(args[0])) { Installer.uninstall(new File(args[1])); return; }
        if (args != null && args.length > 0 && "--install-format".equals(args[0])) { Installer.openWizard(null); return; }
        SwingUtilities.invokeLater(() -> {
            UiTheme.init();
            new StudioApp(args).show();
        });
    }

    static final class MainPanel extends JPanel {
        final JFrame frame;
        final CardLayout cards = new CardLayout();
        final JPanel root = new JPanel(cards);
        String currentCard = "home";
        final UiTheme.AeroButton[] navButtons = new UiTheme.AeroButton[4];
        static final String[] NAV_KEYS = {"home", "convert", "gallery", "viewer"};
        static final String[] NAV_TITLES = {"Главная", "Конвертер", "Картотека", "Просмотр"};

        File sourceFile = null;
        BufferedImage sourceImage = null;
        BufferedImage sourceForCompare = null;
        Object viewImage = null;
        BufferedImage viewRender = null;
        BufferedImage previewRender = null;
        volatile Object workingImage = null;
        double zoom = 1.0, panX = 0, panY = 0;
        Point lastDrag = null;
        boolean showOriginalCompare = false;
        volatile int outBytes = 0;
        volatile double similarity = 0;
        final AtomicBoolean stopFlag = new AtomicBoolean(false);
        File openedLimgFile = null;
        String status = "Добро пожаловать в LIMG Studio";
        final JLabel statusLabel = new JLabel();
        final JProgressBar progress = new JProgressBar(0, 100);

        // Converter controls (LIMG v4)
        static final String[] PROFILE_NAMES = {
                "Идеальное", "Норм", "Меньше", "Ультра сжатие", "Минимальный вес", "Свой (вручную)"
        };
        final JComboBox<String> cbProfile = new JComboBox<>(PROFILE_NAMES);
        final JComboBox<String> cbMode = new JComboBox<>(new String[]{"Авто (вписать в размер)", "Точный размер (без подгонки)"});
        final JComboBox<String> cbTarget = new JComboBox<>(new String[]{"10 KB", "20 KB", "35 KB", "60 KB", "100 KB", "150 KB", "250 KB"});
        final JSpinner spBase = new JSpinner(new SpinnerNumberModel(512, 120, 1024, 16));
        final JComboBox<String> cbBits = new JComboBox<>(new String[]{"4 бита (16 цветов/блок)", "5 бит (32 цвета/блок)", "6 бит (64 цвета/блок)", "8 бит (256 цветов/блок)"});
        final JComboBox<String> cbTile = new JComboBox<>(new String[]{"16 px", "24 px", "32 px", "48 px", "64 px"});
        final JSlider sldDither = new JSlider(0, 100, 40);
        final JSlider sldSharp = new JSlider(0, 100, 30);
        final JComboBox<String> cbSmooth = new JComboBox<>(new String[]{"Чёткие края (рекомендуется)", "Мягкое сглаживание"});
        final JComboBox<String> cbPalette = new JComboBox<>(new String[]{"Авто (лучший цвет)", "Монохром", "RGB / полный цвет", "Ретро 16 цветов"});
        final JCheckBox cbWatermark = new JCheckBox("Подпись LIMG 6px", true);
        boolean applyingProfile = false;
        final JLabel lblSource = new JLabel("Источник: не выбран");
        final JLabel lblInfo = new JLabel("Откройте фото и нажмите «Конвертировать».");
        final JLabel lblStats = new JLabel();
        JButton btnConvert;
        JButton btnSaveLimg;
        JButton btnStop;
        File lastSaveDir = null;
        ImageIcon limgIcon = loadIcon();

        // Gallery state
        final Preferences prefs = Preferences.userRoot().node("limgstudio/ui");
        final DefaultListModel<File> galleryModel = new DefaultListModel<>();
        final JList<File> galleryList = new JList<>();        // kept for compatibility / keyboard model
        final JLabel galleryPreview = new JLabel("", SwingConstants.CENTER);
        final JLabel galleryInfo = new JLabel("Выберите папку с .limg файлами");
        File galleryFolder = null;
        final List<File> galleryFiles = new ArrayList<>();    // visible .limg files (sorted/filtered)
        final List<File> galleryFolders = new ArrayList<>();  // subfolders
        File selectedGalleryFile = null;
        final JTextField searchField = new JTextField();
        final JComboBox<String> sortCombo = new JComboBox<>(new String[]{"По имени", "По размеру", "По дате"});
        final JLabel galleryStats = new JLabel();
        final JPanel thumbGrid = new JPanel();
        final JScrollPane galleryScroll = UiTheme.scroll(thumbGrid);
        final JLabel detailName = new JLabel();
        final JLabel detailMeta = new JLabel();
        final JTextArea detailPath = new JTextArea();
        final JButton btnGalleryOpen = UiTheme.btn("Открыть в просмотрщике", UiTheme.Style.PRIMARY);
        final JButton btnGalleryPng = UiTheme.btn("Экспорт PNG");
        final JButton btnGalleryFolder = UiTheme.btn("Показать в папке");
        final Map<String, ImageIcon> thumbCache = Collections.synchronizedMap(new LinkedHashMap<String, ImageIcon>(300, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, ImageIcon> eldest) { return size() > 360; }
        });
        final ExecutorService thumbExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "limg-thumb"); t.setDaemon(true); return t;
        });
        int galleryGen = 0;
        final JPanel recentPanel = new JPanel();

        // Viewer controls
        final JButton btnPrev = UiTheme.btn("◀");
        final JButton btnNext = UiTheme.btn("▶");
        final JLabel viewerTitle = new JLabel("Просмотр .LIMG");
        final JLabel viewerBadges = new JLabel();
        final UiTheme.AeroButton btnCompare = (UiTheme.AeroButton) UiTheme.btn("Сравнить с оригиналом", UiTheme.Style.SUBTLE);
        final UiTheme.AeroButton btnCompareConvert = (UiTheme.AeroButton) UiTheme.btn("Оригинал", UiTheme.Style.SUBTLE);
        final JLabel viewerInfo = new JLabel();

        MainPanel(JFrame frame) {
            this.frame = frame;
            setLayout(new BorderLayout(0, 0));
            setBackground(UiTheme.BG);
            JPanel top = new JPanel(new BorderLayout());
            top.add(buildHeader(), BorderLayout.NORTH);
            top.add(buildNavBar(), BorderLayout.SOUTH);
            add(top, BorderLayout.NORTH);
            root.setOpaque(false);
            root.add(buildHome(), "home");
            root.add(buildConverter(), "convert");
            root.add(buildGallery(), "gallery");
            root.add(buildViewer(), "viewer");
            add(root, BorderLayout.CENTER);
            add(buildStatus(), BorderLayout.SOUTH);
            cbTarget.setEditable(true);
            applyProfile(1); // "Норм"
            cbProfile.addActionListener(e -> { if (!applyingProfile) applyProfile(cbProfile.getSelectedIndex()); });
            ActionListener customMark = e -> { if (!applyingProfile) cbProfile.setSelectedIndex(PROFILE_NAMES.length - 1); };
            cbMode.addActionListener(customMark); cbTarget.addActionListener(customMark);
            cbBits.addActionListener(customMark); cbTile.addActionListener(customMark);
            cbSmooth.addActionListener(customMark); cbPalette.addActionListener(customMark);
            cbWatermark.addActionListener(customMark);
            sldDither.addChangeListener(e -> customMark.actionPerformed(null));
            sldSharp.addChangeListener(e -> customMark.actionPerformed(null));
            spBase.addChangeListener(e -> customMark.actionPerformed(null));
            UiTheme.styleCombo(cbProfile); UiTheme.styleCombo(cbMode); UiTheme.styleCombo(cbTarget);
            UiTheme.styleCombo(cbBits); UiTheme.styleCombo(cbTile); UiTheme.styleCombo(cbSmooth);
            UiTheme.styleCombo(cbPalette);
            UiTheme.styleCombo(sortCombo);
            UiTheme.styleCheck(cbWatermark);
            UiTheme.styleProgress(progress);
            installDragAndDrop();
            setCompareAvailable(false);
            nav("home");
            String last = prefs.get("lastFolder", "");
            File f = new File(last);
            if (f.isDirectory()) galleryFolder = f;
        }

        private ImageIcon loadIcon() {
            try {
                java.net.URL url = StudioApp.class.getResource("/assets/limg-icon.png");
                if (url != null) { Image img = ImageIO.read(url).getScaledInstance(96, 96, Image.SCALE_SMOOTH); return new ImageIcon(img); }
                File f = new File(appDir(), "assets/limg-icon.png");
                if (f.exists()) { Image img = ImageIO.read(f).getScaledInstance(96, 96, Image.SCALE_SMOOTH); return new ImageIcon(img); }
            } catch (Exception ignored) {}
            return null;
        }

        private JComponent buildHeader() {
            JPanel header = UiTheme.aeroStrip();
            header.setLayout(new BorderLayout(12, 0));
            header.setBorder(new EmptyBorder(8, 16, 8, 16));
            header.setPreferredSize(new Dimension(0, 62));

            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
            left.setOpaque(false);
            if (limgIcon != null) {
                left.add(new JLabel(new ImageIcon(((ImageIcon) limgIcon).getImage().getScaledInstance(38, 38, Image.SCALE_SMOOTH))));
            }
            JPanel names = new JPanel();
            names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
            names.setOpaque(false);
            JLabel title = new JLabel("LIMG Studio");
            title.setFont(new Font("Segoe UI", Font.BOLD, 20));
            title.setForeground(Color.WHITE);
            JLabel sub = new JLabel("Конвертация, картотека и просмотр .limg");
            sub.setFont(new Font("Segoe UI", Font.PLAIN, 12));
            sub.setForeground(new Color(225, 240, 255));
            names.add(title); names.add(sub);
            left.add(names);
            header.add(left, BorderLayout.WEST);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            right.setOpaque(false);
            JLabel ver = UiTheme.badge("v" + Updater.APP_VERSION, new Color(255, 255, 255, 45), Color.WHITE);
            right.add(ver);
            JButton upd = UiTheme.btn("Проверить обновления", UiTheme.Style.GLASS);
            upd.addActionListener(e -> checkUpdatesManual());
            right.add(upd);
            JButton setup = UiTheme.btn("Установка / Формат", UiTheme.Style.GLASS);
            setup.addActionListener(e -> installFormat());
            right.add(setup);
            header.add(right, BorderLayout.EAST);
            return header;
        }

        private JComponent buildNavBar() {
            JPanel nav = UiTheme.lightToolbar();
            nav.setLayout(new FlowLayout(FlowLayout.LEFT, 8, 6));
            for (int i = 0; i < NAV_KEYS.length; i++) {
                final String key = NAV_KEYS[i];
                UiTheme.AeroButton b = UiTheme.btn(NAV_TITLES[i], UiTheme.Style.SUBTLE);
                b.setPreferredSize(new Dimension(128, 32));
                b.addActionListener(e -> nav(key));
                navButtons[i] = b;
                nav.add(b);
            }
            nav.add(Box.createHorizontalStrut(8));
            JLabel hint = UiTheme.muted("Перетащите фото или .limg в окно");
            nav.add(hint);
            return nav;
        }

        private JComponent buildStatus() {
            JPanel s = UiTheme.lightToolbar();
            s.setLayout(new BorderLayout(10, 0));
            s.setBorder(new CompoundBorder(new MatteBorder(1, 0, 0, 0, UiTheme.LINE2), new EmptyBorder(5, 12, 5, 12)));
            statusLabel.setFont(UiTheme.FONT);
            statusLabel.setForeground(UiTheme.MUTED);
            s.add(statusLabel, BorderLayout.CENTER);
            progress.setPreferredSize(new Dimension(180, 16));
            s.add(progress, BorderLayout.EAST);
            return s;
        }

        void nav(String key) {
            currentCard = key;
            cards.show(root, key);
            for (int i = 0; i < NAV_KEYS.length; i++) navButtons[i].setActive(NAV_KEYS[i].equals(key));
            if ("gallery".equals(key)) {
                if (galleryFolder == null) openGalleryFolder();
                else refreshGallery();
                if (galleryFolder == null) { nav("home"); return; }
                setStatus("Картотека: " + galleryFolder.getAbsolutePath(), -1);
            } else if ("home".equals(key)) {
                refreshRecent();
                setStatus("Главное меню", -1);
            } else if ("convert".equals(key)) {
                setStatus("Конвертация в .LIMG", -1);
            } else {
                setStatus("Просмотр .LIMG", -1);
            }
            repaint();
        }

        void setStatus(String text, int pct) {
            status = text == null ? "" : text;
            statusLabel.setText(status);
            if (pct >= 0) { progress.setVisible(true); progress.setValue(Math.max(0, Math.min(100, pct))); }
            else { progress.setValue(0); progress.setVisible(false); }
        }

        JMenuBar buildMenuBar() {
            JMenuBar mb = new JMenuBar();
            JMenu file = new JMenu("Файл");
            JMenuItem home = new JMenuItem("Главная"); home.addActionListener(e -> showHome());
            JMenuItem o1 = new JMenuItem("Выбрать фото..."); o1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_I, InputEvent.CTRL_DOWN_MASK)); o1.addActionListener(e -> chooseSourceImage());
            JMenuItem o2 = new JMenuItem("Открыть .LIMG..."); o2.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK)); o2.addActionListener(e -> openLimg());
            JMenuItem s1 = new JMenuItem("Сохранить .LIMG..."); s1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK)); s1.addActionListener(e -> saveLimg());
            JMenuItem e1 = new JMenuItem("Экспорт PNG..."); e1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK)); e1.addActionListener(e -> exportPng());
            JMenuItem ex = new JMenuItem("Выход"); ex.addActionListener(e -> System.exit(0));
            file.add(home); file.addSeparator(); file.add(o1); file.add(o2); file.addSeparator(); file.add(s1); file.add(e1); file.addSeparator(); file.add(ex);
            JMenu tools = new JMenu("Инструменты");
            JMenuItem setup = new JMenuItem("Установка / ассоциация .LIMG..."); setup.addActionListener(e -> installFormat());
            JMenuItem gallery = new JMenuItem("Открыть картотеку (папку)..."); gallery.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK)); gallery.addActionListener(e -> openGalleryFolder());
            JMenuItem batch = new JMenuItem("Пакетная конвертация..."); batch.addActionListener(e -> batchConvert());
            JMenuItem uninstall = new JMenuItem("Удалить LIMG Studio..."); uninstall.addActionListener(e -> uninstallApp());
            JMenuItem upd = new JMenuItem("Проверить обновления..."); upd.addActionListener(e -> checkUpdatesManual());
            JMenuItem about = new JMenuItem("О программе"); about.addActionListener(e -> showAbout());
            tools.add(setup); tools.add(gallery); tools.add(batch); tools.addSeparator(); tools.add(uninstall); tools.addSeparator(); tools.add(upd); tools.add(about);
            JMenu view = new JMenu("Вид");
            JMenuItem z1 = new JMenuItem("Увеличить"); z1.addActionListener(e -> { zoom *= 1.2; repaint(); });
            JMenuItem z2 = new JMenuItem("Уменьшить"); z2.addActionListener(e -> { zoom /= 1.2; repaint(); });
            JMenuItem z3 = new JMenuItem("Вписать"); z3.addActionListener(e -> { zoom = 1; panX = 0; panY = 0; repaint(); });
            JMenuItem cmp = new JMenuItem("Сравнить с оригиналом"); cmp.addActionListener(e -> toggleCompare());
            view.add(z1); view.add(z2); view.add(z3); view.addSeparator(); view.add(cmp);
            mb.add(file); mb.add(tools); mb.add(view);
            return mb;
        }

        // ---------------- HOME ----------------
        private JComponent buildHome() {
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(232, 239, 247));
            p.setBorder(new EmptyBorder(20, 26, 16, 26));

            JPanel banner = UiTheme.card(new Color(248, 251, 255), new Color(180, 202, 226));
            banner.setLayout(new BorderLayout(18, 12));
            banner.setBorder(new EmptyBorder(20, 24, 20, 24));
            JPanel bLeft = new JPanel();
            bLeft.setLayout(new BoxLayout(bLeft, BoxLayout.Y_AXIS));
            bLeft.setOpaque(false);
            JLabel t = new JLabel("Добро пожаловать в LIMG Studio");
            t.setFont(UiTheme.FONT_TITLE); t.setForeground(new Color(36, 74, 114)); t.setAlignmentX(0);
            JLabel d = new JLabel("<html><div style='color:#405870;line-height:1.55'>"
                    + "Делайте картинки <b>намного меньше</b> в формате <b>.limg</b> с хорошим качеством, "
                    + "собирайте свою картотеку и открывайте файлы в пару кликов."
                    + "</div></html>");
            d.setFont(UiTheme.FONT); d.setAlignmentX(0);
            bLeft.add(t); bLeft.add(Box.createVerticalStrut(8)); bLeft.add(d);
            banner.add(bLeft, BorderLayout.CENTER);
            if (limgIcon != null) banner.add(new JLabel(limgIcon), BorderLayout.EAST);
            p.add(banner, BorderLayout.NORTH);

            JPanel mid = new JPanel(new GridLayout(1, 3, 16, 16));
            mid.setOpaque(false);
            mid.setBorder(new EmptyBorder(18, 0, 16, 0));
            mid.add(actionCard("Конвертировать фото", "Выбрать изображение и сделать компактный .limg",
                    limgIcon != null ? new ImageIcon(((ImageIcon) limgIcon).getImage().getScaledInstance(72, 72, Image.SCALE_SMOOTH))
                            : UiTheme.drawSearchIcon(72), UiTheme.Style.SUCCESS,
                    () -> { nav("convert"); chooseSourceImage(); }));
            mid.add(actionCard("Картотека .limg", "Просматривайте папку или флешку как визуальную галерею",
                    UiTheme.drawGalleryIcon(72), UiTheme.Style.PRIMARY, () -> showGallery()));
            mid.add(actionCard("Установка и формат", "Ассоциация .limg, иконка, ярлыки и Java 8 для Win7",
                    UiTheme.drawGearIcon(72), UiTheme.Style.STANDARD, () -> installFormat()));
            p.add(mid, BorderLayout.CENTER);

            JPanel bottom = new JPanel(new BorderLayout(14, 0));
            bottom.setOpaque(false);
            JPanel rec = UiTheme.card(UiTheme.CARD, UiTheme.LINE2);
            rec.setLayout(new BorderLayout());
            rec.setBorder(new EmptyBorder(12, 14, 12, 14));
            JLabel recTitle = UiTheme.section("Недавние .limg");
            rec.add(recTitle, BorderLayout.NORTH);
            recentPanel.setLayout(new BoxLayout(recentPanel, BoxLayout.Y_AXIS));
            recentPanel.setOpaque(false);
            rec.add(recentPanel, BorderLayout.CENTER);
            bottom.add(rec, BorderLayout.CENTER);
            JPanel tip = UiTheme.card(UiTheme.AMBER_BG, UiTheme.AMBER_LINE);
            tip.setLayout(new BorderLayout());
            tip.setBorder(new EmptyBorder(12, 14, 12, 14));
            tip.add(UiTheme.section("Совет"), BorderLayout.NORTH);
            tip.add(UiTheme.note("Просто <b>перетащите</b> фото или .limg прямо в окно.<br>"
                    + "В картотеке стрелки ← → листают файлы, Enter открывает."), BorderLayout.CENTER);
            bottom.add(tip, BorderLayout.EAST);
            bottom.setPreferredSize(new Dimension(0, 170));
            p.add(bottom, BorderLayout.SOUTH);
            refreshRecent();
            return p;
        }

        private JPanel actionCard(String title, String text, Icon icon, UiTheme.Style style, Runnable action) {
            JPanel outer = UiTheme.card();
            outer.setLayout(new BorderLayout());
            outer.setBorder(new EmptyBorder(4, 4, 4, 4));
            UiTheme.AeroButton b = UiTheme.btn("", style);
            b.setLayout(new BorderLayout(8, 10));
            b.setHorizontalAlignment(SwingConstants.CENTER);
            b.setBorder(new EmptyBorder(16, 12, 16, 12));
            b.setForeground(style == UiTheme.Style.PRIMARY || style == UiTheme.Style.SUCCESS ? Color.WHITE : UiTheme.TEXT);
            JLabel ic = new JLabel(icon, SwingConstants.CENTER);
            JLabel tt = new JLabel("<html><div style='text-align:center'><b style='font-size:16px;color:"
                    + (style == UiTheme.Style.PRIMARY || style == UiTheme.Style.SUCCESS ? "#ffffff" : "#244a72")
                    + "'>" + UiTheme.escape(title) + "</b><br><span style='color:"
                    + (style == UiTheme.Style.PRIMARY || style == UiTheme.Style.SUCCESS ? "#e8f5ff" : "#4f6478")
                    + "'>" + UiTheme.escape(text) + "</span></div></html>", SwingConstants.CENTER);
            tt.setFont(UiTheme.FONT);
            b.add(ic, BorderLayout.NORTH);
            b.add(tt, BorderLayout.CENTER);
            b.addActionListener(e -> action.run());
            outer.add(b, BorderLayout.CENTER);
            return outer;
        }

        private void refreshRecent() {
            recentPanel.removeAll();
            int n = 0;
            for (int i = 0; i < 6; i++) {
                String path = prefs.get("recent" + i, "");
                File f = new File(path);
                if (!f.isFile()) continue;
                n++;
                final File file = f;
                JButton b = UiTheme.btn(f.getName(), UiTheme.Style.SUBTLE);
                b.setHorizontalAlignment(SwingConstants.LEFT);
                b.setToolTipText(f.getAbsolutePath());
                b.setMaximumSize(new Dimension(600, 26));
                b.addActionListener(e -> openLimgFile(file));
                recentPanel.add(b);
            }
            if (n == 0) recentPanel.add(UiTheme.muted("Пока нет открытых файлов — откройте первый .limg"));
            recentPanel.revalidate();
            recentPanel.repaint();
        }

        private void rememberRecent(File f) {
            String path = f.getAbsolutePath();
            List<String> list = new ArrayList<>();
            list.add(path);
            for (int i = 0; i < 6; i++) {
                String old = prefs.get("recent" + i, "");
                if (!old.isEmpty() && !old.equals(path)) list.add(old);
            }
            for (int i = 0; i < 6 && i < list.size(); i++) prefs.put("recent" + i, list.get(i));
        }

        // ---------------- CONVERTER ----------------
        private JComponent buildConverter() {
            JPanel p = new JPanel(new BorderLayout(0, 0));
            p.setOpaque(false);
            p.add(buildLeft(), BorderLayout.WEST);
            JPanel center = new JPanel(new BorderLayout());
            center.setOpaque(false);
            JPanel top = UiTheme.lightToolbar();
            top.setLayout(new BorderLayout(8, 0));
            top.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, UiTheme.LINE2), new EmptyBorder(8, 14, 8, 14)));
            lblInfo.setFont(new Font("Segoe UI", Font.BOLD, 13));
            lblInfo.setForeground(UiTheme.TEXT);
            top.add(lblInfo, BorderLayout.WEST);
            JPanel topRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
            topRight.setOpaque(false);
            btnCompareConvert.addActionListener(e -> toggleCompare());
            topRight.add(btnCompareConvert);
            lblStats.setHorizontalAlignment(SwingConstants.RIGHT);
            topRight.add(lblStats);
            top.add(topRight, BorderLayout.EAST);
            center.add(top, BorderLayout.NORTH);
            center.add(new PreviewCanvas(), BorderLayout.CENTER);
            p.add(center, BorderLayout.CENTER);
            return p;
        }

        private JComponent buildLeft() {
            JPanel outer = new JPanel(new BorderLayout(0, 0));
            outer.setBorder(new MatteBorder(0, 0, 0, 1, UiTheme.LINE2));
            outer.setPreferredSize(new Dimension(348, 100));

            JPanel head = UiTheme.aeroStrip();
            head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
            head.setBorder(new EmptyBorder(11, 14, 11, 14));
            head.setPreferredSize(new Dimension(0, 60));
            JLabel t = new JLabel("Конвертация в .LIMG");
            t.setFont(new Font("Segoe UI", Font.BOLD, 17)); t.setForeground(Color.WHITE); t.setAlignmentX(0);
            JLabel s = new JLabel("LIMG v4 • локальные палитры и чёткие края");
            s.setFont(UiTheme.FONT); s.setForeground(new Color(225, 240, 255)); s.setAlignmentX(0);
            head.add(t); head.add(s);
            outer.add(head, BorderLayout.NORTH);

            JPanel left = new JPanel();
            left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
            left.setBackground(UiTheme.SURFACE);
            left.setBorder(new EmptyBorder(0, 0, 12, 0));

            left.add(sectionInset("Источник"));
            lblSource.setAlignmentX(0); lblSource.setFont(UiTheme.FONT); lblSource.setForeground(UiTheme.MUTED);
            lblSource.setBorder(new EmptyBorder(0, 4, 6, 4));
            left.add(lblSource);
            JPanel srcBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            srcBtns.setOpaque(false); srcBtns.setAlignmentX(0);
            JButton bPick = UiTheme.btn("Выбрать фото...", UiTheme.Style.PRIMARY, 128);
            bPick.addActionListener(e -> chooseSourceImage());
            JButton bBatch = UiTheme.btn("Пакетно...");
            bBatch.addActionListener(e -> batchConvert());
            srcBtns.add(bPick); srcBtns.add(bBatch);
            left.add(srcBtns);
            left.add(Box.createVerticalStrut(12));

            left.add(sectionInset("Качество (профиль)"));
            left.add(fieldInset("Готовый профиль", cbProfile));
            left.add(noteInset("<b>Идеальное</b> — максимум деталей, <b>Норм</b> — баланс, "
                    + "<b>Меньше / Ультра / Минимальный вес</b> — компактнее. "
                    + "Любая ручная правка включает профиль «Свой»."));
            left.add(Box.createVerticalStrut(10));

            left.add(sectionInset("Ручные настройки"));
            left.add(fieldInset("Подгонка размера", cbMode));
            left.add(fieldInset("Целевой размер (KB, можно ввести своё)", cbTarget));
            left.add(fieldInset("База: длинная сторона (пикселей)", spBase));
            left.add(fieldInset("Цветов на блок", cbBits));
            left.add(fieldInset("Размер блока", cbTile));
            left.add(sliderInset("Дизеринг (плавность переходов)", sldDither));
            left.add(sliderInset("Резкость", sldSharp));
            left.add(fieldInset("Сглаживание", cbSmooth));
            left.add(fieldInset("Палитра / стиль", cbPalette));
            cbWatermark.setAlignmentX(0); UiTheme.styleCheck(cbWatermark);
            cbWatermark.setBorder(new EmptyBorder(0, 14, 6, 14));
            left.add(cbWatermark);
            left.add(Box.createVerticalStrut(10));

            btnConvert = UiTheme.btn("Конвертировать в .LIMG", UiTheme.Style.SUCCESS);
            btnConvert.setAlignmentX(0);
            btnConvert.setFont(new Font("Segoe UI", Font.BOLD, 14));
            btnConvert.setPreferredSize(new Dimension(300, 38));
            btnConvert.setMaximumSize(new Dimension(316, 38));
            btnConvert.addActionListener(e -> startConversion());
            left.add(btnConvert);
            left.add(Box.createVerticalStrut(6));
            btnSaveLimg = UiTheme.btn("Сохранить .LIMG...", UiTheme.Style.PRIMARY);
            btnSaveLimg.setAlignmentX(0);
            btnSaveLimg.setFont(new Font("Segoe UI", Font.BOLD, 12));
            btnSaveLimg.setMaximumSize(new Dimension(316, 32));
            btnSaveLimg.addActionListener(e -> saveLimg());
            left.add(btnSaveLimg);
            left.add(Box.createVerticalStrut(6));
            btnStop = UiTheme.btn("Остановить", UiTheme.Style.DANGER);
            btnStop.setAlignmentX(0);
            btnStop.setMaximumSize(new Dimension(316, 28));
            btnStop.addActionListener(e -> { stopFlag.set(true); setStatus("Остановка...", -1); });
            left.add(btnStop);
            left.add(Box.createVerticalStrut(12));

            JPanel tip = UiTheme.card(UiTheme.AMBER_BG, UiTheme.AMBER_LINE);
            tip.setLayout(new BorderLayout());
            tip.setBorder(new EmptyBorder(10, 11, 10, 11));
            tip.setAlignmentX(0);
            tip.setMaximumSize(new Dimension(316, 96));
            tip.add(UiTheme.note("<b>v4:</b> свой набор цветов для каждого блока — фото выглядит чище при том же весе. "
                    + "Все старые .limg (v1–v3) открываются как раньше."), BorderLayout.CENTER);
            left.add(tip);

            JScrollPane scroll = new JScrollPane(left);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(null);
            scroll.getViewport().setBackground(UiTheme.SURFACE);
            outer.add(scroll, BorderLayout.CENTER);
            return outer;
        }

        private void applyProfile(int idx) {
            if (idx < 0 || idx >= LimgV4Encoder.Profile.values().length) return;
            applyingProfile = true;
            try {
                LimgV4Encoder.Settings ps = LimgV4Encoder.Profile.values()[idx].settings;
                cbMode.setSelectedIndex(0);
                cbTarget.setSelectedItem(ps.targetKb + " KB");
                spBase.setValue(ps.baseLong);
                cbBits.setSelectedIndex(clampIndex(ps.bits - 4, cbBits.getItemCount()));
                cbTile.setSelectedIndex(tileIndex(ps.tileSize));
                sldDither.setValue(ps.ditherPct);
                sldSharp.setValue(ps.sharpnessPct);
                cbSmooth.setSelectedIndex(ps.renderMode == 0 ? 1 : 0);
                cbPalette.setSelectedIndex(0);
                cbWatermark.setSelected(idx != LimgV4Encoder.Profile.MINIMAL.ordinal());
                cbProfile.setSelectedIndex(idx);
            } finally {
                applyingProfile = false;
            }
        }

        private LimgV4Encoder.Settings currentSettings() {
            LimgV4Encoder.Settings s = new LimgV4Encoder.Settings();
            s.auto = cbMode.getSelectedIndex() == 0;
            s.targetKb = Math.max(4, Math.min(2000, parseTarget((String) cbTarget.getSelectedItem())));
            s.baseLong = ((Number) spBase.getValue()).intValue();
            s.bits = 4 + cbBits.getSelectedIndex();
            int[] tiles = {16, 24, 32, 48, 64};
            s.tileSize = tiles[Math.max(0, Math.min(tiles.length - 1, cbTile.getSelectedIndex()))];
            s.ditherPct = sldDither.getValue();
            s.sharpnessPct = sldSharp.getValue();
            s.renderMode = cbSmooth.getSelectedIndex() == 0 ? 1 : 0;
            s.paletteMode = paletteFromIndex(cbPalette.getSelectedIndex());
            s.watermark = cbWatermark.isSelected();
            s.minimalSize = cbProfile.getSelectedIndex() == LimgV4Encoder.Profile.MINIMAL.ordinal();
            s.seed = 12345L;
            return s;
        }

        private static int clampIndex(int i, int count) { return Math.max(0, Math.min(count - 1, i)); }
        private static int tileIndex(int size) {
            int[] tiles = {16, 24, 32, 48, 64};
            for (int i = 0; i < tiles.length; i++) if (tiles[i] == size) return i;
            return 2;
        }

        private JLabel sectionInset(String t) {
            JLabel l = UiTheme.section(t);
            l.setBorder(new EmptyBorder(0, 14, 6, 14));
            return l;
        }

        private JComponent fieldInset(String label, JComponent comp) {
            JPanel p = new JPanel(new BorderLayout(0, 3));
            p.setOpaque(false); p.setAlignmentX(0);
            p.setMaximumSize(new Dimension(320, 56));
            p.setBorder(new EmptyBorder(0, 14, 7, 14));
            JLabel l = new JLabel(label); l.setFont(new Font("Segoe UI", Font.PLAIN, 11)); l.setForeground(UiTheme.MUTED);
            p.add(l, BorderLayout.NORTH);
            p.add(comp, BorderLayout.CENTER);
            return p;
        }

        private JComponent noteInset(String html) {
            JComponent n = UiTheme.note(html);
            n.setAlignmentX(0);
            n.setMaximumSize(new Dimension(316, 90));
            return n;
        }

        private JComponent sliderInset(String label, JSlider slider) {
            slider.setOpaque(false);
            slider.setPaintTicks(false);
            slider.setPaintLabels(false);
            JPanel p = new JPanel(new BorderLayout(0, 1));
            p.setOpaque(false); p.setAlignmentX(0);
            p.setMaximumSize(new Dimension(320, 50));
            p.setBorder(new EmptyBorder(0, 14, 5, 14));
            JLabel l = new JLabel(label); l.setFont(new Font("Segoe UI", Font.PLAIN, 11)); l.setForeground(UiTheme.MUTED);
            p.add(l, BorderLayout.NORTH);
            p.add(slider, BorderLayout.CENTER);
            return p;
        }

        // ---------------- GALLERY (КАРТОТЕКА) ----------------
        private JComponent buildGallery() {
            JPanel p = new JPanel(new BorderLayout(0, 0));
            p.setOpaque(false);

            JPanel top = UiTheme.lightToolbar();
            top.setLayout(new BorderLayout(8, 0));
            top.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, UiTheme.LINE2), new EmptyBorder(8, 12, 8, 12)));
            JPanel leftBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            leftBtns.setOpaque(false);
            JButton bChooseFolder = UiTheme.btn("Выбрать папку", UiTheme.Style.PRIMARY);
            bChooseFolder.addActionListener(e -> openGalleryFolder());
            JButton bUp = UiTheme.btn("Наверх");
            bUp.addActionListener(e -> goUpGallery());
            JButton bRefresh = UiTheme.btn("Обновить");
            bRefresh.addActionListener(e -> refreshGallery());
            leftBtns.add(bChooseFolder); leftBtns.add(bUp); leftBtns.add(bRefresh);
            top.add(leftBtns, BorderLayout.WEST);

            JPanel rightBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            rightBtns.setOpaque(false);
            searchField.setPreferredSize(new Dimension(210, 28));
            searchField.setBorder(UiTheme.fieldBorder());
            searchField.setToolTipText("Поиск по имени файла");
            searchField.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { fillGalleryGrid(); }
                public void removeUpdate(DocumentEvent e) { fillGalleryGrid(); }
                public void changedUpdate(DocumentEvent e) { fillGalleryGrid(); }
            });
            sortCombo.setPreferredSize(new Dimension(135, 28));
            sortCombo.addActionListener(e -> fillGalleryGrid());
            rightBtns.add(UiTheme.muted("Поиск:"));
            rightBtns.add(searchField);
            rightBtns.add(UiTheme.muted("Сортировка:"));
            rightBtns.add(sortCombo);
            top.add(rightBtns, BorderLayout.EAST);
            p.add(top, BorderLayout.NORTH);

            JPanel second = UiTheme.lightToolbar();
            second.setLayout(new BorderLayout());
            second.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, UiTheme.LINE2), new EmptyBorder(5, 12, 5, 12)));
            galleryInfo.setFont(UiTheme.FONT);
            galleryInfo.setForeground(UiTheme.TEXT);
            second.add(galleryInfo, BorderLayout.WEST);
            galleryStats.setFont(new Font("Segoe UI", Font.BOLD, 12));
            galleryStats.setForeground(UiTheme.BLUE_DARK);
            second.add(galleryStats, BorderLayout.EAST);
            p.add(second, BorderLayout.NORTH);

            thumbGrid.setBackground(UiTheme.CARD);
            thumbGrid.addComponentListener(new ComponentAdapter() {
                @Override public void componentResized(ComponentEvent e) { updateGridColumns(); }
            });
            galleryScroll.getViewport().addComponentListener(new ComponentAdapter() {
                @Override public void componentResized(ComponentEvent e) { updateGridColumns(); }
            });
            galleryScroll.setBorder(null);

            JPanel detail = UiTheme.card(UiTheme.CARD, UiTheme.LINE2);
            detail.setLayout(new BorderLayout(10, 10));
            detail.setBorder(new EmptyBorder(14, 14, 14, 14));
            detail.setPreferredSize(new Dimension(320, 100));
            JPanel dTop = new JPanel(new BorderLayout());
            dTop.setOpaque(false);
            dTop.add(UiTheme.section("Выбранный файл"), BorderLayout.NORTH);
            galleryPreview.setVerticalTextPosition(SwingConstants.BOTTOM);
            galleryPreview.setHorizontalTextPosition(SwingConstants.CENTER);
            galleryPreview.setFont(UiTheme.FONT);
            galleryPreview.setForeground(UiTheme.MUTED);
            galleryPreview.setBorder(new EmptyBorder(8, 0, 8, 0));
            dTop.add(galleryPreview, BorderLayout.CENTER);
            detail.add(dTop, BorderLayout.CENTER);

            JPanel dBottom = new JPanel();
            dBottom.setLayout(new BoxLayout(dBottom, BoxLayout.Y_AXIS));
            dBottom.setOpaque(false);
            detailName.setFont(new Font("Segoe UI", Font.BOLD, 14));
            detailName.setForeground(new Color(36, 74, 114));
            detailName.setAlignmentX(0);
            detailMeta.setFont(UiTheme.FONT);
            detailMeta.setForeground(UiTheme.MUTED);
            detailMeta.setAlignmentX(0);
            detailPath.setEditable(false);
            detailPath.setOpaque(false);
            detailPath.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            detailPath.setForeground(new Color(105, 125, 145));
            detailPath.setLineWrap(true); detailPath.setWrapStyleWord(true);
            detailPath.setBorder(new EmptyBorder(4, 0, 8, 0));
            dBottom.add(detailName); dBottom.add(Box.createVerticalStrut(3));
            dBottom.add(detailMeta); dBottom.add(detailPath);
            btnGalleryOpen.setAlignmentX(0); btnGalleryOpen.setMaximumSize(new Dimension(280, 30));
            btnGalleryPng.setAlignmentX(0); btnGalleryPng.setMaximumSize(new Dimension(280, 30));
            btnGalleryFolder.setAlignmentX(0); btnGalleryFolder.setMaximumSize(new Dimension(280, 30));
            btnGalleryOpen.addActionListener(e -> openSelectedGalleryItem());
            btnGalleryPng.addActionListener(e -> exportSelectedGalleryPng());
            btnGalleryFolder.addActionListener(e -> {
                if (selectedGalleryFile != null) {
                    try { Desktop.getDesktop().open(selectedGalleryFile.getParentFile()); }
                    catch (Exception ex) { showError("Не удалось открыть папку", ex); }
                }
            });
            dBottom.add(btnGalleryOpen); dBottom.add(Box.createVerticalStrut(5));
            dBottom.add(btnGalleryPng); dBottom.add(Box.createVerticalStrut(5));
            dBottom.add(btnGalleryFolder);
            detail.add(dBottom, BorderLayout.SOUTH);

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, galleryScroll, detail);
            split.setDividerLocation(900);
            split.setResizeWeight(1.0);
            split.setBorder(new EmptyBorder(12, 12, 12, 12));
            split.setBackground(UiTheme.BG);
            p.add(split, BorderLayout.CENTER);
            return p;
        }

        private void updateGridColumns() {
            int avail = galleryScroll.getViewport().getWidth();
            if (avail <= 0) avail = thumbGrid.getWidth();
            if (avail <= 0) avail = 800;
            int cols = Math.max(1, (avail - 20 + 12) / (172 + 12));
            if (thumbGrid.getLayout() instanceof GridLayout) {
                GridLayout gl = (GridLayout) thumbGrid.getLayout();
                if (gl.getColumns() != cols) {
                    thumbGrid.setLayout(new GridLayout(0, cols, 12, 12));
                    thumbGrid.revalidate();
                }
            } else {
                thumbGrid.setLayout(new GridLayout(0, cols, 12, 12));
                thumbGrid.revalidate();
            }
        }

        void openGalleryFolder() {
            JFileChooser fc = new JFileChooser(galleryFolder != null ? galleryFolder
                    : (sourceFile != null ? sourceFile.getParentFile() : new File(System.getProperty("user.home"))));
            fc.setDialogTitle("Выберите папку с .limg файлами (картотека)");
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setAcceptAllFileFilterUsed(false);
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) loadGallery(fc.getSelectedFile());
            else if (galleryFolder == null) nav("home");
        }

        void goUpGallery() {
            if (galleryFolder != null && galleryFolder.getParentFile() != null) loadGallery(galleryFolder.getParentFile());
        }

        void loadGallery(File folder) {
            if (folder == null || !folder.isDirectory()) return;
            galleryFolder = folder;
            prefs.put("lastFolder", folder.getAbsolutePath());
            selectedGalleryFile = null;
            searchField.setText("");
            galleryInfo.setText("Картотека: " + folder.getAbsolutePath());
            refreshGallery();
        }

        void refreshGallery() {
            if (galleryFolder == null || !galleryFolder.isDirectory()) return;
            galleryInfo.setText("Картотека: " + galleryFolder.getAbsolutePath());
            final File dir = galleryFolder;
            galleryGen++;
            final int gen = galleryGen;
            Thread t = new Thread(() -> {
                File[] all = dir.listFiles();
                List<File> dirs = new ArrayList<>();
                List<File> files = new ArrayList<>();
                if (all != null) for (File f : all) {
                    if (f.isDirectory() && !f.isHidden()) dirs.add(f);
                    else if (f.isFile() && f.getName().toLowerCase().endsWith(".limg")) files.add(f);
                }
                Collections.sort(dirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                sortFiles(files);
                SwingUtilities.invokeLater(() -> {
                    if (gen != galleryGen) return;
                    galleryFolders.clear(); galleryFolders.addAll(dirs);
                    galleryModel.clear();
                    for (File f : files) galleryModel.addElement(f);
                    fillGalleryGrid();
                });
            }, "limg-gallery-scan");
            t.setDaemon(true);
            t.start();
        }

        private void sortFiles(List<File> files) {
            int mode = sortCombo.getSelectedIndex();
            if (mode == 1) files.sort((a, b) -> Long.compare(b.length(), a.length()));
            else if (mode == 2) files.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            else files.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        }

        void fillGalleryGrid() {
            String q = searchField.getText().trim().toLowerCase();
            List<File> files = new ArrayList<>();
            for (int i = 0; i < galleryModel.size(); i++) {
                File f = galleryModel.getElementAt(i);
                if (q.isEmpty() || f.getName().toLowerCase().contains(q)) files.add(f);
            }
            galleryFiles.clear(); galleryFiles.addAll(files);
            long total = 0; for (File f : files) total += f.length();
            galleryStats.setText(files.size() + " файлов • " + formatBytes(total)
                    + (q.isEmpty() ? "" : " (найдено)"));
            galleryGen++;
            final int gen = galleryGen;
            thumbGrid.removeAll();
            for (File d : galleryFolders) {
                if (!q.isEmpty() && !d.getName().toLowerCase().contains(q)) continue;
                thumbGrid.add(new GalleryCard(d, true, gen));
            }
            if (galleryFolders.isEmpty() && files.isEmpty()) {
                JPanel empty = new JPanel();
                empty.setLayout(new BoxLayout(empty, BoxLayout.Y_AXIS));
                empty.setOpaque(false);
                empty.add(Box.createVerticalStrut(60));
                JLabel e1 = new JLabel("<html><div style='text-align:center;font-size:16px;font-weight:bold;color:#2a557d'>"
                        + "Здесь пока нет .limg файлов</div></html>", SwingConstants.CENTER);
                empty.add(e1);
                empty.add(Box.createVerticalStrut(8));
                empty.add(new JLabel("<html><div style='text-align:center;color:#4f6478'>"
                        + "Нажмите «Выбрать папку» или перетащите папку в окно.<br>"
                        + "Внутри папок тоже можно листать — папки показываются первыми.</div></html>", SwingConstants.CENTER));
                thumbGrid.setLayout(new BorderLayout());
                thumbGrid.add(empty, BorderLayout.CENTER);
            } else {
                updateGridColumns();
                for (File f : files) thumbGrid.add(new GalleryCard(f, false, gen));
            }
            thumbGrid.revalidate();
            thumbGrid.repaint();
            if (selectedGalleryFile != null && !files.contains(selectedGalleryFile)) {
                selectedGalleryFile = null;
                clearDetail();
            } else if (selectedGalleryFile != null) {
                showDetail(selectedGalleryFile);
            } else if (!files.isEmpty()) {
                selectGalleryFile(files.get(0));
            } else {
                clearDetail();
            }
        }

        private void clearDetail() {
            galleryPreview.setIcon(null);
            galleryPreview.setText("Выберите файл в картотеке");
            detailName.setText("");
            detailMeta.setText("");
            detailPath.setText("");
            btnGalleryOpen.setEnabled(false);
            btnGalleryPng.setEnabled(false);
            btnGalleryFolder.setEnabled(false);
        }

        void selectGalleryFile(File f) {
            selectedGalleryFile = f;
            for (Component c : thumbGrid.getComponents()) {
                if (c instanceof GalleryCard) ((GalleryCard) c).updateSelected();
            }
            showDetail(f);
            thumbGrid.repaint();
        }

        private void showDetail(File f) {
            btnGalleryOpen.setEnabled(true);
            btnGalleryPng.setEnabled(true);
            btnGalleryFolder.setEnabled(true);
            final int gen = galleryGen;
            thumbExecutor.submit(() -> {
                try {
                    Object img = LimgIO.readAny(f);
                    int w = getW(img), h = getH(img);
                    int[] ps = previewSize(w, h);
                    BufferedImage rendered = renderAny(img, ps[0], ps[1]);
                    ImageIcon full = new ImageIcon(rendered);
                    Image scaled = fitImage(rendered, 280, 230);
                    final ImageIcon icon = new ImageIcon(scaled);
                    final String ver = versionName(img);
                    final String base = baseSizeText(img);
                    SwingUtilities.invokeLater(() -> {
                        if (gen != galleryGen || !f.equals(selectedGalleryFile)) return;
                        galleryPreview.setIcon(icon);
                        galleryPreview.setText("");
                        detailName.setText(f.getName());
                        detailMeta.setText(ver + " • " + w + "×" + h + (base.isEmpty() ? "" : " • база " + base)
                                + " • " + formatBytes(f.length()));
                        detailPath.setText(f.getAbsolutePath());
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        if (gen != galleryGen || !f.equals(selectedGalleryFile)) return;
                        galleryPreview.setIcon(null);
                        galleryPreview.setText("Ошибка чтения: " + ex.getMessage());
                        detailName.setText(f.getName());
                        detailMeta.setText(formatBytes(f.length()));
                        detailPath.setText(f.getAbsolutePath());
                    });
                }
            });
        }

        private ImageIcon thumbnailFor(File f) {
            String key = f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length();
            ImageIcon cached = thumbCache.get(key);
            if (cached != null) return cached;
            try {
                Object img = LimgIO.readAny(f);
                int[] ps = previewSize(getW(img), getH(img));
                BufferedImage rendered = renderAny(img, ps[0], ps[1]);
                Image scaled = fitImage(rendered, 164, 116);
                ImageIcon icon = new ImageIcon(scaled);
                thumbCache.put(key, icon);
                return icon;
            } catch (Exception ex) {
                return null;
            }
        }

        private static Image fitImage(BufferedImage src, int maxW, int maxH) {
            double k = Math.min((double) maxW / src.getWidth(), (double) maxH / src.getHeight());
            int w = Math.max(1, (int) Math.round(src.getWidth() * Math.min(1, k)));
            int h = Math.max(1, (int) Math.round(src.getHeight() * Math.min(1, k)));
            return src.getScaledInstance(w, h, Image.SCALE_SMOOTH);
        }

        void stepGallerySelection(int delta) {
            if (galleryFiles.isEmpty()) return;
            int idx = galleryFiles.indexOf(selectedGalleryFile);
            idx = idx < 0 ? 0 : Math.max(0, Math.min(galleryFiles.size() - 1, idx + delta));
            selectGalleryFile(galleryFiles.get(idx));
        }

        void openSelectedGalleryItem() {
            File f = selectedGalleryFile;
            if (f == null) { JOptionPane.showMessageDialog(frame, "Выберите файл в картотеке."); return; }
            openLimgFile(f);
        }

        private void exportSelectedGalleryPng() {
            if (selectedGalleryFile == null) return;
            try {
                Object img = LimgIO.readAny(selectedGalleryFile);
                exportPng(img, stripExt(selectedGalleryFile.getName()));
            } catch (Exception ex) { showError("Ошибка открытия для экспорта", ex); }
        }

        private final class GalleryCard extends JPanel {
            final File file;
            final boolean folder;
            final int gen;
            ImageIcon thumb;
            boolean selected;
            boolean hover;
            static final int W = 168, H = 164;

            GalleryCard(File file, boolean folder, int gen) {
                this.file = file; this.folder = folder; this.gen = gen;
                setOpaque(false);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setPreferredSize(new Dimension(W, H));
                addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                    @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                    @Override public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() >= 2) {
                            if (GalleryCard.this.folder) loadGallery(GalleryCard.this.file);
                            else openLimgFile(GalleryCard.this.file);
                        } else {
                            if (!GalleryCard.this.folder) selectGalleryFile(GalleryCard.this.file);
                        }
                    }
                });
                if (!folder) {
                    thumbExecutor.submit(() -> {
                        ImageIcon t = thumbnailFor(file);
                        SwingUtilities.invokeLater(() -> {
                            if (gen == galleryGen) { this.thumb = t; repaint(); }
                        });
                    });
                }
            }

            void updateSelected() {
                boolean was = selected;
                selected = !folder && file.equals(selectedGalleryFile);
                if (was != selected) repaint();
            }

            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                Color bg = selected ? new Color(226, 240, 255) : (hover ? new Color(246, 250, 255) : Color.WHITE);
                Color border = selected ? new Color(58, 127, 196) : (hover ? new Color(140, 180, 222) : new Color(196, 211, 226));
                UiTheme.paintCard(g, 0, 0, w, h, 7, bg, border, selected);
                int imgW = w - 10, imgH = h - 46;
                int ix = 5, iy = 5;
                g.setColor(new Color(214, 222, 232));
                g.fillRoundRect(ix, iy, imgW, imgH, 5, 5);
                if (folder) {
                    Icon ic = UiTheme.drawFolderIcon(64);
                    ic.paintIcon(this, g, ix + (imgW - 64) / 2, iy + (imgH - 64) / 2 - 4);
                } else if (thumb != null) {
                    Image im = thumb.getImage();
                    int tw = im.getWidth(this), th = im.getHeight(this);
                    if (tw > 0 && th > 0) {
                        double k = Math.min((double) (imgW - 6) / tw, (double) (imgH - 6) / th);
                        int dw = Math.max(1, (int) (tw * k)), dh = Math.max(1, (int) (th * k));
                        g.drawImage(im, ix + (imgW - dw) / 2, iy + (imgH - dh) / 2, dw, dh, this);
                    }
                } else {
                    g.setColor(new Color(130, 160, 190));
                    g.setFont(new Font("Segoe UI", Font.BOLD, 22));
                    String s = "LIMG";
                    FontMetrics fm = g.getFontMetrics();
                    g.drawString(s, ix + (imgW - fm.stringWidth(s)) / 2, iy + imgH / 2 + 7);
                }
                String name = file.getName();
                Font nf = new Font("Segoe UI", Font.BOLD, 11);
                g.setFont(nf);
                FontMetrics fm = g.getFontMetrics();
                while (fm.stringWidth(name) > w - 12 && name.length() > 4) name = name.substring(0, name.length() - 2) + "…";
                g.setColor(new Color(36, 74, 114));
                g.drawString(name, 7, h - 24);
                g.setFont(new Font("Segoe UI", Font.PLAIN, 10));
                g.setColor(UiTheme.MUTED);
                String sub = folder ? "Папка" : formatBytes(file.length());
                g.drawString(sub, 7, h - 10);
                g.dispose();
            }
        }

        // ---------------- VIEWER ----------------
        private JComponent buildViewer() {
            JPanel p = new JPanel(new BorderLayout(0, 0));
            p.setOpaque(false);
            JPanel top = UiTheme.lightToolbar();
            top.setLayout(new BorderLayout(10, 0));
            top.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, UiTheme.LINE2), new EmptyBorder(8, 12, 8, 12)));
            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            left.setOpaque(false);
            btnPrev.setPreferredSize(new Dimension(34, 28));
            btnNext.setPreferredSize(new Dimension(34, 28));
            btnPrev.addActionListener(e -> stepGallery(-1));
            btnNext.addActionListener(e -> stepGallery(1));
            left.add(btnPrev); left.add(btnNext);
            viewerTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
            viewerTitle.setForeground(UiTheme.TEXT);
            left.add(viewerTitle);
            left.add(viewerBadges);
            top.add(left, BorderLayout.WEST);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            right.setOpaque(false);
            JButton fit = UiTheme.btn("Вписать"); fit.addActionListener(e -> { zoom = 1; panX = 0; panY = 0; repaint(); });
            JButton one = UiTheme.btn("1:1"); one.addActionListener(e -> { zoom = 0; panX = 0; panY = 0; repaint(); });
            JButton zin = UiTheme.btn("+"); zin.setPreferredSize(new Dimension(32, 28)); zin.addActionListener(e -> { zoom *= 1.25; repaint(); });
            JButton zout = UiTheme.btn("−"); zout.setPreferredSize(new Dimension(32, 28)); zout.addActionListener(e -> { zoom /= 1.25; repaint(); });
            btnCompare.addActionListener(e -> toggleCompare());
            right.add(fit); right.add(one); right.add(zout); right.add(zin);
            right.add(Box.createHorizontalStrut(6));
            right.add(btnCompare);
            JButton bExport = UiTheme.btn("Экспорт PNG", UiTheme.Style.PRIMARY);
            bExport.addActionListener(e -> exportPng());
            JButton bSave = UiTheme.btn("Сохранить .LIMG");
            bSave.addActionListener(e -> saveLimg());
            JButton bGallery = UiTheme.btn("Картотека");
            bGallery.addActionListener(e -> showGallery());
            right.add(bExport); right.add(bSave); right.add(bGallery);
            top.add(right, BorderLayout.EAST);
            p.add(top, BorderLayout.NORTH);

            PreviewCanvas canvas = new PreviewCanvas();
            p.add(canvas, BorderLayout.CENTER);

            JPanel bottom = UiTheme.lightToolbar();
            bottom.setBorder(new CompoundBorder(new MatteBorder(1, 0, 0, 0, UiTheme.LINE2), new EmptyBorder(5, 12, 5, 12)));
            viewerInfo.setFont(UiTheme.FONT);
            viewerInfo.setForeground(UiTheme.MUTED);
            bottom.add(viewerInfo, BorderLayout.CENTER);
            p.add(bottom, BorderLayout.SOUTH);
            return p;
        }

        void setCompareAvailable(boolean available) {
            sourceForCompare = available ? sourceImage : null;
            if (!available) showOriginalCompare = false;
            btnCompare.setEnabled(available);
            btnCompareConvert.setEnabled(available);
            String tip = available ? "Показать исходное фото для сравнения"
                    : "Сравнение доступно после загрузки фото";
            btnCompare.setToolTipText(tip);
            btnCompareConvert.setToolTipText(tip);
            btnCompare.setActive(showOriginalCompare);
            btnCompareConvert.setActive(showOriginalCompare);
        }

        void toggleCompare() {
            if (sourceForCompare == null) return;
            showOriginalCompare = !showOriginalCompare;
            btnCompare.setActive(showOriginalCompare);
            btnCompareConvert.setActive(showOriginalCompare);
            setStatus(showOriginalCompare ? "Показан оригинал" : "Показан результат .limg", -1);
            repaint();
        }

        void stepGallery(int delta) {
            if (galleryFiles.isEmpty()) return;
            int idx = galleryFiles.indexOf(openedLimgFile);
            if (idx < 0) idx = 0;
            int next = Math.max(0, Math.min(galleryFiles.size() - 1, idx + delta));
            openLimgFile(galleryFiles.get(next));
        }

        // ---------------- SHARED CANVAS ----------------
        class PreviewCanvas extends JPanel {
            PreviewCanvas() {
                setBackground(new Color(214, 222, 232));
                MouseAdapter ma = new MouseAdapter() {
                    public void mousePressed(MouseEvent e) {
                        lastDrag = e.getPoint();
                        if (e.getClickCount() == 2) { zoom = (zoom == 1) ? 0 : 1; panX = 0; panY = 0; repaint(); }
                    }
                    public void mouseDragged(MouseEvent e) {
                        if (lastDrag != null) { panX += e.getX() - lastDrag.x; panY += e.getY() - lastDrag.y; lastDrag = e.getPoint(); repaint(); }
                    }
                    public void mouseReleased(MouseEvent e) { lastDrag = null; }
                    public void mouseWheelMoved(MouseWheelEvent e) { zoomAround(e.getWheelRotation() < 0 ? 1.12 : 0.9, e.getPoint()); }
                };
                addMouseListener(ma); addMouseMotionListener(ma); addMouseWheelListener(ma);
                setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            }

            private void zoomAround(double f, Point p) {
                double old = effectiveZoom();
                double nz = Math.max(0.05, Math.min(30, old * f));
                double ratio = nz / old;
                panX = (int) ((panX - p.x + getWidth() / 2.0) * ratio + p.x - getWidth() / 2.0);
                panY = (int) ((panY - p.y + getHeight() / 2.0) * ratio + p.y - getHeight() / 2.0);
                zoom = nz * baseScale();
                repaint();
            }

            private double baseScale() {
                BufferedImage toShow = currentShow();
                if (toShow == null || getWidth() <= 40 || getHeight() <= 40) return 1;
                return Math.min((double) (getWidth() - 44) / toShow.getWidth(), (double) (getHeight() - 44) / toShow.getHeight());
            }

            private double effectiveZoom() {
                return (zoom == 0) ? 1.0 : zoom / Math.max(0.00001, baseScale());
            }

            private BufferedImage currentShow() {
                BufferedImage toShow = (showOriginalCompare && sourceForCompare != null) ? sourceForCompare
                        : (viewRender != null ? viewRender : previewRender);
                if (toShow == null && sourceImage != null) toShow = sourceImage;
                return toShow;
            }

            @Override protected void paintComponent(Graphics g0) {
                super.paintComponent(g0);
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int W = getWidth(), H = getHeight(), s = 14;
                for (int y = 0; y < H; y += s) for (int x = 0; x < W; x += s) {
                    g.setColor(((x / s + y / s) % 2 == 0) ? new Color(211, 219, 229) : new Color(199, 209, 221));
                    g.fillRect(x, y, s, s);
                }
                BufferedImage toShow = currentShow();
                if (toShow != null) {
                    int iw = toShow.getWidth(), ih = toShow.getHeight();
                    double base = Math.min((double) (W - 44) / iw, (double) (H - 44) / ih);
                    double sc = (zoom == 0) ? 1.0 : base * zoom;
                    int dw = Math.max(1, (int) Math.round(iw * sc)), dh = Math.max(1, (int) Math.round(ih * sc));
                    int dx = (W - dw) / 2 + (int) panX, dy = (H - dh) / 2 + (int) panY;
                    g.setColor(new Color(0, 0, 0, 32));
                    g.fillRoundRect(dx + 7, dy + 7, dw, dh, 6, 6);
                    g.drawImage(toShow, dx, dy, dw, dh, null);
                    g.setColor(new Color(120, 135, 152));
                    g.drawRect(dx - 1, dy - 1, dw + 1, dh + 1);
                    int pct = (int) Math.round(sc * 100);
                    JLabel badge = UiTheme.blueBadge((showOriginalCompare && sourceForCompare != null ? "Оригинал • " : "") + pct + "%");
                    Dimension bs = badge.getPreferredSize();
                    badge.setBounds(W - bs.width - 14, 12, bs.width, bs.height);
                    badge.paint(g);
                } else {
                    String msg = "Перетащите фото или .limg файл в окно";
                    String msg2 = "или выберите его через кнопку выше";
                    g.setColor(new Color(75, 95, 118));
                    g.setFont(new Font("Segoe UI", Font.BOLD, 19));
                    FontMetrics fm = g.getFontMetrics();
                    g.drawString(msg, (W - fm.stringWidth(msg)) / 2, H / 2 - 8);
                    g.setFont(UiTheme.FONT);
                    fm = g.getFontMetrics();
                    g.drawString(msg2, (W - fm.stringWidth(msg2)) / 2, H / 2 + 20);
                }
                g.dispose();
            }
        }

        // ---------------- DRAG & DROP ----------------
        private void installDragAndDrop() {
            new DropTarget(this, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
                @Override public void dragEnter(DropTargetDragEvent dtde) {
                    if (extractFiles(dtde.getTransferable()).isEmpty()) dtde.rejectDrag();
                    else dtde.acceptDrag(DnDConstants.ACTION_COPY);
                }
                @Override public void dragOver(DropTargetDragEvent dtde) {
                    if (extractFiles(dtde.getTransferable()).isEmpty()) dtde.rejectDrag();
                    else dtde.acceptDrag(DnDConstants.ACTION_COPY);
                }
                @Override public void drop(DropTargetDropEvent dtde) {
                    try {
                        dtde.acceptDrop(DnDConstants.ACTION_COPY);
                        List<File> files = extractFiles(dtde.getTransferable());
                        dtde.dropComplete(!files.isEmpty());
                        if (!files.isEmpty()) handleDroppedFiles(files);
                    } catch (Exception ex) {
                        dtde.dropComplete(false);
                    }
                }
            });
        }

        private static List<File> extractFiles(java.awt.datatransfer.Transferable t) {
            List<File> out = new ArrayList<>();
            try {
                if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    Object o = t.getTransferData(DataFlavor.javaFileListFlavor);
                    if (o instanceof List<?>) for (Object x : (List<?>) o) if (x instanceof File) out.add((File) x);
                    return out;
                }
                DataFlavor uriFlavor = new DataFlavor("text/uri-list;class=java.lang.String");
                if (t.isDataFlavorSupported(uriFlavor)) {
                    String s = (String) t.getTransferData(uriFlavor);
                    for (String line : s.split("\\r?\\n")) {
                        line = line.trim();
                        if (line.startsWith("file:")) {
                            try { out.add(new File(new URI(line))); } catch (Exception ignored) {}
                        }
                    }
                }
            } catch (Exception ignored) {}
            return out;
        }

        private void handleDroppedFiles(List<File> files) {
            File first = files.get(0);
            if (first.isDirectory()) { nav("gallery"); loadGallery(first); return; }
            String n = first.getName().toLowerCase();
            if (n.endsWith(".limg")) {
                if (files.size() > 1 && first.getParentFile() != null) {
                    nav("gallery"); loadGallery(first.getParentFile()); selectGalleryFile(first);
                } else openLimgFile(first);
                return;
            }
            BufferedImage img = readImageSafe(first);
            if (img != null) {
                sourceFile = first; sourceImage = img;
                viewImage = null; viewRender = null; previewRender = null; workingImage = null;
                zoom = 1; panX = 0; panY = 0;
                setCompareAvailable(true);
                lblSource.setText("Источник: " + first.getName() + " (" + img.getWidth() + "×" + img.getHeight() + ")");
                lblStats.setText("");
                nav("convert"); updateInfo(); repaint();
            } else {
                showError("Не удалось открыть файл", new IllegalArgumentException("Поддерживаются .limg, JPG, PNG, BMP, WEBP и папки"));
            }
        }

        // ---------------- FILE ACTIONS ----------------
        private static BufferedImage readImageSafe(File f) {
            try { return ImageIO.read(f); } catch (Exception e) { return null; }
        }

        void showHome() { nav("home"); }
        void showGallery() { nav("gallery"); }
        void showViewerHome() { showGallery(); }

        void chooseSourceImage() {
            JFileChooser fc = new JFileChooser(sourceFile != null ? sourceFile.getParentFile() : null);
            fc.setDialogTitle("Выберите фото для конвертации");
            fc.setFileFilter(new FileNameExtensionFilter("Изображения (JPG, PNG, BMP, WEBP)", "jpg", "jpeg", "png", "bmp", "webp"));
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                try {
                    File f = fc.getSelectedFile();
                    BufferedImage img = ImageIO.read(f);
                    if (img == null) throw new IllegalArgumentException("Не удалось прочитать изображение");
                    sourceFile = f; sourceImage = img;
                    viewImage = null; viewRender = null; previewRender = null; workingImage = null;
                    outBytes = 0; similarity = 0;
                    zoom = 1; panX = 0; panY = 0;
                    setCompareAvailable(true);
                    lblSource.setText("Источник: " + f.getName() + " (" + img.getWidth() + "×" + img.getHeight() + ", " + formatBytes(f.length()) + ")");
                    lblStats.setText("");
                    if (!"convert".equals(currentCard)) nav("convert");
                    updateInfo();
                    setStatus("Фото загружено: " + f.getName(), -1);
                    repaint();
                } catch (Exception ex) { showError("Ошибка загрузки", ex); }
            }
        }

        void openLimg() {
            JFileChooser fc = new JFileChooser(openedLimgFile != null ? openedLimgFile.getParentFile() : null);
            fc.setDialogTitle("Открыть .limg");
            fc.setFileFilter(new FileNameExtensionFilter("LIMG image (*.limg)", "limg"));
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) openLimgFile(fc.getSelectedFile());
        }

        void openLimgFile(File file) {
            try {
                Object img = LimgIO.readAny(file);
                viewImage = img;
                int[] ps = previewSize(getW(img), getH(img));
                previewRender = renderAny(img, ps[0], ps[1]);
                viewRender = previewRender;
                zoom = 1; panX = 0; panY = 0;
                setCompareAvailable(false);
                openedLimgFile = file;
                rememberRecent(file);
                viewerTitle.setText(file.getName());
                viewerBadges.removeAll();
                viewerBadges.add(UiTheme.blueBadge(versionName(img)));
                viewerBadges.add(UiTheme.greenBadge(formatBytes(file.length())));
                String base = baseSizeText(img);
                viewerInfo.setText("Размер: " + getW(img) + "×" + getH(img)
                        + (base.isEmpty() ? "" : "   •   База: " + base)
                        + "   •   Колесо — зум, ЛКМ — перемещение, двойной клик — вписать/1:1"
                        + (galleryFiles.contains(file) ? "   •   ← → — следующий/предыдущий файл" : ""));
                if (!"viewer".equals(currentCard)) nav("viewer");
                setStatus("Открыт: " + file.getName(), -1);
                updateInfo();
                repaint();
            } catch (Exception ex) { showError("Ошибка открытия .limg", ex); }
        }

        void saveLimg() {
            Object img = (workingImage != null ? workingImage : viewImage);
            if (img == null) { JOptionPane.showMessageDialog(frame, "Нет изображения для сохранения."); return; }
            JFileChooser fc = new JFileChooser(lastSaveDir != null ? lastSaveDir
                    : (sourceFile != null ? sourceFile.getParentFile() : null));
            fc.setSelectedFile(new File(suggestName() + ".limg"));
            fc.setFileFilter(new FileNameExtensionFilter("LIMG image (*.limg)", "limg"));
            if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                try {
                    File f = fc.getSelectedFile();
                    if (!f.getName().toLowerCase().endsWith(".limg")) f = new File(f.getParentFile(), f.getName() + ".limg");
                    if (img instanceof LimgV4Image) LimgV4IO.write((LimgV4Image) img, f);
                    else if (img instanceof LimgV3Image) LimgV3IO.write((LimgV3Image) img, f);
                    else if (img instanceof LimgV2Image) LimgV2IO.write((LimgV2Image) img, f);
                    else { JOptionPane.showMessageDialog(frame, "Этот формат нельзя сохранить здесь."); return; }
                    lastSaveDir = f.getParentFile();
                    rememberRecent(f);
                    setStatus("Сохранено: " + f.getName(), -1);
                    JOptionPane.showMessageDialog(frame, "Сохранено:\n" + f.getAbsolutePath() + "\nРазмер: " + formatBytes(f.length()));
                } catch (Exception ex) { showError("Ошибка сохранения", ex); }
            }
            repaint();
        }

        void exportPng() {
            Object img = (viewImage != null ? viewImage : workingImage);
            if (img == null) { JOptionPane.showMessageDialog(frame, "Нет изображения для экспорта."); return; }
            exportPng(img, suggestName());
        }

        private void exportPng(Object img, String baseName) {
            int refW = getW(img), refH = getH(img);
            String[] options = {"Оригинал (" + refW + "×" + refH + ")", "1080p", "4K (3840)", "Свое..."};
            int choice = JOptionPane.showOptionDialog(frame, "Разрешение PNG", "Экспорт PNG",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
            if (choice < 0) return;
            int tw = refW, th = refH;
            if (choice == 1) { th = 1080; tw = Math.max(1, (int) Math.round((double) refW * 1080.0 / refH)); }
            else if (choice == 2) { tw = 3840; th = Math.max(1, (int) Math.round((double) refH * 3840.0 / refW)); }
            else if (choice == 3) {
                String s = JOptionPane.showInputDialog(frame, "Ширина x Высота (например 1920x1080):", refW + "x" + refH);
                if (s == null) return;
                try { String[] parts = s.toLowerCase().replace(" ", "").split("x"); tw = Integer.parseInt(parts[0]); th = Integer.parseInt(parts[1]); }
                catch (Exception ex) { JOptionPane.showMessageDialog(frame, "Неверный формат"); return; }
            }
            JFileChooser fc = new JFileChooser();
            fc.setSelectedFile(new File(baseName + "_" + tw + "x" + th + ".png"));
            if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                try {
                    File f = fc.getSelectedFile();
                    if (!f.getName().toLowerCase().endsWith(".png")) f = new File(f.getParentFile(), f.getName() + ".png");
                    BufferedImage rendered = renderAny(img, tw, th);
                    ImageIO.write(rendered, "png", f);
                    setStatus("PNG сохранен: " + f.getName(), -1);
                    JOptionPane.showMessageDialog(frame, "PNG сохранен:\n" + f.getAbsolutePath());
                } catch (Exception ex) { showError("Ошибка экспорта", ex); }
            }
            repaint();
        }

        void startConversion() {
            if (sourceImage == null) { chooseSourceImage(); if (sourceImage == null) return; }
            final LimgV4Encoder.Settings s = currentSettings();
            stopFlag.set(false); outBytes = 0; similarity = 0; workingImage = null;
            previewRender = null; zoom = 1; panX = 0; panY = 0;
            btnConvert.setEnabled(false);
            setStatus("Конвертация в LIMG v4...", 10);
            updateInfo();
            final BufferedImage src = sourceImage;
            Thread t = new Thread(() -> {
                try {
                    LimgV4Image result = LimgV4Encoder.encode(src, s, stopFlag, p -> {
                        workingImage = p.image; outBytes = p.bytes; similarity = p.similarity;
                        int[] ps = previewSize(p.image.refWidth, p.image.refHeight);
                        previewRender = LimgV4Renderer.render(p.image, ps[0], ps[1]);
                        SwingUtilities.invokeLater(() -> { setStatus("Конвертация в LIMG v4...", 70); updateInfo(); repaint(); });
                    });
                    workingImage = result;
                    outBytes = encodedBytes(result);
                    similarity = similarityCalc(src, result);
                    int[] ps = previewSize(result.refWidth, result.refHeight);
                    previewRender = LimgV4Renderer.render(result, ps[0], ps[1]);
                    viewImage = result; viewRender = previewRender;
                    SwingUtilities.invokeLater(() -> {
                        setStatus("Готово — можно сохранить .limg или экспортировать PNG", 100);
                        btnConvert.setEnabled(true); updateInfo(); repaint();
                        int choice = JOptionPane.showConfirmDialog(frame,
                                "Конвертация завершена! Сохранить картинку в нашем формате .LIMG на компьютер?\n\n"
                                + "Файл: " + suggestName() + ".limg\n"
                                + "Размер: " + formatBytes(outBytes)
                                + (sourceFile != null ? "  (было: " + formatBytes(sourceFile.length()) + ")" : ""),
                                "Сохранить .LIMG", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                        if (choice == JOptionPane.YES_OPTION) saveLimg();
                    });
                } catch (OutOfMemoryError oom) {
                    SwingUtilities.invokeLater(() -> {
                        setStatus("Недостаточно памяти", -1);
                        btnConvert.setEnabled(true);
                        JOptionPane.showMessageDialog(frame,
                                "Недостаточно памяти для конвертации.\nНа 32-битной Windows закройте другие программы и/или используйте изображение меньшего размера.",
                                "Ошибка конвертации", JOptionPane.ERROR_MESSAGE);
                        repaint();
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        setStatus("Ошибка конвертации", -1);
                        btnConvert.setEnabled(true);
                        showError("Ошибка конвертации", ex);
                        repaint();
                    });
                }
            }, "limg-v4");
            t.setDaemon(true);
            t.start();
        }

        void batchConvert() {
            JFileChooser fc = new JFileChooser(sourceFile != null ? sourceFile.getParentFile() : new File(System.getProperty("user.home")));
            fc.setDialogTitle("Выберите изображения для пакетной конвертации");
            fc.setMultiSelectionEnabled(true);
            fc.setFileFilter(new FileNameExtensionFilter("Изображения (JPG, PNG, BMP, WEBP)", "jpg", "jpeg", "png", "bmp", "webp"));
            if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            File[] inputs = fc.getSelectedFiles();
            if (inputs == null || inputs.length == 0) return;

            JFileChooser outFc = new JFileChooser(inputs[0].getParentFile());
            outFc.setDialogTitle("Выберите папку для .limg файлов");
            outFc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            outFc.setAcceptAllFileFilterUsed(false);
            if (outFc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            final File outDir = outFc.getSelectedFile();
            if (outDir == null) return;

            final LimgV4Encoder.Settings s = currentSettings();

            stopFlag.set(false);
            btnConvert.setEnabled(false);
            if (!"convert".equals(currentCard)) nav("convert");
            final File[] files = inputs;
            Thread t = new Thread(() -> {
                int ok = 0, fail = 0;
                StringBuilder errs = new StringBuilder();
                for (int i = 0; i < files.length; i++) {
                    if (stopFlag.get()) break;
                    final int idx = i;
                    final File in = files[i];
                    SwingUtilities.invokeLater(() -> {
                        setStatus("Пакет: " + (idx + 1) + "/" + files.length + " — " + in.getName(), (int) (idx * 100.0 / files.length));
                        lblSource.setText("Источник: " + in.getName());
                        repaint();
                    });
                    try {
                        BufferedImage src = ImageIO.read(in);
                        if (src == null) throw new IllegalArgumentException("Не удалось прочитать изображение");
                        LimgV4Image result = LimgV4Encoder.encode(src, s, stopFlag, p -> {});
                        String base = stripExt(in.getName());
                        File out = new File(outDir, base + ".limg");
                        int n = 2;
                        while (out.exists()) { out = new File(outDir, base + "_" + n + ".limg"); n++; }
                        LimgV4IO.write(result, out);
                        ok++;
                    } catch (Exception ex) { fail++; if (errs.length() < 800) errs.append("\n").append(in.getName()).append(": ").append(ex.getMessage()); }
                    catch (OutOfMemoryError oom) { fail++; if (errs.length() < 800) errs.append("\n").append(in.getName()).append(": недостаточно памяти"); }
                }
                final int fok = ok, ffail = fail;
                final String ferr = errs.toString();
                SwingUtilities.invokeLater(() -> {
                    btnConvert.setEnabled(true);
                    setStatus(stopFlag.get() ? "Пакетная конвертация остановлена" : "Пакетная конвертация завершена", 100);
                    String msg = "Готово: " + fok + " из " + files.length + "\nПапка: " + outDir.getAbsolutePath();
                    if (ffail > 0) msg += "\nОшибок: " + ffail + ferr;
                    JOptionPane.showMessageDialog(frame, msg, "Пакетная конвертация", ffail > 0 ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
                    repaint();
                });
            }, "limg-batch-convert");
            t.setDaemon(true);
            t.start();
        }

        private void installFormat() {
            if (!Installer.isWindows()) {
                JOptionPane.showMessageDialog(frame, "Установка доступна только в Windows.", "LIMG Studio", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Installer.openWizard(frame);
        }

        private void checkUpdatesManual() { Updater.checkManual(frame, openedLimgFile); }

        private void showAbout() {
            JOptionPane.showMessageDialog(frame,
                    "LIMG Studio\nВерсия: " + Updater.APP_VERSION + "\n\n"
                            + "Новый формат .limg v4: локальные палитры по блокам и чёткая\n"
                            + "edge-aware интерполяция — лучше качество при том же размере.\n"
                            + "Все старые файлы .limg (v1, v2, v3) продолжают открываться.\n\n"
                            + "GitHub: https://github.com/Doinwor/LIMG-Studio\n"
                            + "Сайт: https://doinwor.github.io/LIMG-Studio/",
                    "О программе", JOptionPane.INFORMATION_MESSAGE);
        }

        private void uninstallApp() {
            if (!Installer.isWindows()) {
                JOptionPane.showMessageDialog(frame, "Удаление доступно только в Windows.", "LIMG Studio", JOptionPane.WARNING_MESSAGE);
                return;
            }
            int ans = JOptionPane.showConfirmDialog(frame,
                    "Удалить LIMG Studio с компьютера?\nБудут удалены файлы установки, ассоциация .limg и ярлыки.",
                    "Удаление LIMG Studio", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (ans != JOptionPane.YES_OPTION) return;
            String installed = Installer.queryRegValue(
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\LIMGStudio", "InstallLocation");
            File dir = (installed != null && new File(installed).isDirectory()) ? new File(installed) : Installer.appDir();
            Installer.uninstall(dir);
        }

        // ---------------- HELPERS ----------------
        private static int[] previewSize(int w, int h) {
            final int maxSide = 1600;
            int tw = Math.max(1, w), th = Math.max(1, h);
            int longSide = Math.max(tw, th);
            if (longSide > maxSide) {
                double k = maxSide / (double) longSide;
                tw = Math.max(1, (int) Math.round(tw * k));
                th = Math.max(1, (int) Math.round(th * k));
            }
            return new int[]{tw, th};
        }

        static File appDirStatic() { return appDir(); }

        private static File appDir() {
            try {
                File jar = new File(StudioApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                File dir = jar.isFile() ? jar.getParentFile() : jar;
                if (dir != null) {
                    if ("out".equalsIgnoreCase(dir.getName()) && dir.getParentFile() != null
                            && new File(dir.getParentFile(), "LIMGStudio.jar").exists()) return dir.getParentFile();
                    return dir;
                }
            } catch (Exception ignored) {}
            return new File(".").getAbsoluteFile();
        }

        private void updateInfo() {
            StringBuilder sb = new StringBuilder();
            if (sourceFile != null) sb.append("Источник: ").append(sourceFile.getName())
                    .append(" (").append(formatBytes(sourceFile.length())).append(")");
            if (workingImage != null) {
                if (sb.length() > 0) sb.append("   →   ");
                sb.append("LIMG v4: ").append(formatBytes(outBytes)).append(", база ")
                        .append(baseSizeText(workingImage));
                if (workingImage instanceof LimgV4Image) {
                    LimgV4Image v4 = (LimgV4Image) workingImage;
                    sb.append(", ").append(v4.bits).append(" бит/пиксель, блок ").append(v4.tileSize);
                }
            }
            if (similarity > 0) sb.append(String.format("   •   Схожесть: %.1f%%", similarity));
            if (sourceFile != null && outBytes > 0)
                sb.append(String.format("   •   Сжатие: x%.1f (−%.0f%%)", sourceFile.length() / (double) Math.max(1, outBytes),
                        100.0 - 100.0 * outBytes / Math.max(1, sourceFile.length())));
            final String t = sb.length() == 0 ? "Откройте фото и нажмите «Конвертировать»." : sb.toString();
            lblInfo.setText(t);
            lblStats.setText(workingImage != null && sourceFile != null
                    ? String.format("%.1f KB → %s", sourceFile.length() / 1024.0, formatBytes(outBytes)) : "");
        }

        private static String formatBytes(long b) {
            if (b < 1024) return b + " B";
            if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
            return String.format("%.2f MB", b / (1024.0 * 1024.0));
        }

        private static String stripExt(String name) {
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        }

        private static String versionName(Object img) {
            if (img instanceof LimgV4Image) return "LIMG v4";
            if (img instanceof LimgV3Image) return "LIMG v3";
            if (img instanceof LimgV2Image) return "LIMG v2";
            if (img instanceof LimgImage) return "LIMG v1";
            return "LIMG";
        }

        private static String baseSizeText(Object img) {
            if (img instanceof LimgV4Image) return ((LimgV4Image) img).baseWidth + "×" + ((LimgV4Image) img).baseHeight;
            if (img instanceof LimgV3Image) return ((LimgV3Image) img).baseWidth + "×" + ((LimgV3Image) img).baseHeight;
            return "";
        }

        private static int parseTarget(String s) { try { return Integer.parseInt(s.replace(" KB", "").trim()); } catch (Exception e) { return 60; } }
        private static LimgV3Encoder.PaletteMode paletteFromIndex(int i) {
            switch (i) { case 1: return LimgV3Encoder.PaletteMode.MONO; case 2: return LimgV3Encoder.PaletteMode.RGB; case 3: return LimgV3Encoder.PaletteMode.RETRO16; default: return LimgV3Encoder.PaletteMode.AUTO; }
        }

        private static BufferedImage renderAny(Object img, int w, int h) {
            if (img instanceof LimgV4Image) return LimgV4Renderer.render((LimgV4Image) img, w, h);
            if (img instanceof LimgV3Image) return LimgV3Renderer.render((LimgV3Image) img, w, h);
            if (img instanceof LimgV2Image) return LimgV2Renderer.render((LimgV2Image) img, w, h, ((LimgV2Image) img).layers.size());
            if (img instanceof LimgImage) return LimgRenderer.render((LimgImage) img, w, h, ((LimgImage) img).layers.size());
            return new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        }
        private static int getW(Object img) {
            if (img instanceof LimgV4Image) return ((LimgV4Image) img).refWidth;
            if (img instanceof LimgV3Image) return ((LimgV3Image) img).refWidth;
            if (img instanceof LimgV2Image) return ((LimgV2Image) img).refWidth;
            if (img instanceof LimgImage) return ((LimgImage) img).refWidth;
            return 1;
        }
        private static int getH(Object img) {
            if (img instanceof LimgV4Image) return ((LimgV4Image) img).refHeight;
            if (img instanceof LimgV3Image) return ((LimgV3Image) img).refHeight;
            if (img instanceof LimgV2Image) return ((LimgV2Image) img).refHeight;
            if (img instanceof LimgImage) return ((LimgImage) img).refHeight;
            return 1;
        }
        private static int encodedBytes(Object img) {
            try {
                if (img instanceof LimgV4Image) return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV4IO.serializePayload((LimgV4Image) img)).length;
                if (img instanceof LimgV3Image) return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV3IO.serializePayload((LimgV3Image) img)).length;
            } catch (Exception ignored) {}
            return 0;
        }
        private static double similarityCalc(BufferedImage src, Object img) {
            BufferedImage s = scaleSmall(src, 512);
            BufferedImage r = renderAny(img, s.getWidth(), s.getHeight());
            int w = r.getWidth(), h = r.getHeight();
            long sum = 0; int cnt = 0;
            for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) {
                int a = r.getRGB(x, y), b = s.getRGB(x, y);
                int dr = ((a >>> 16) & 255) - ((b >>> 16) & 255);
                int dg = ((a >>> 8) & 255) - ((b >>> 8) & 255);
                int db = (a & 255) - (b & 255);
                sum += dr * dr + dg * dg + db * db; cnt += 3;
            }
            if (cnt == 0) return 100;
            return Math.max(0, Math.min(100, 100 - Math.sqrt(sum / (double) cnt) * 1.2));
        }
        private static BufferedImage scaleSmall(BufferedImage src, int longSide) {
            int w = src.getWidth(), h = src.getHeight();
            double scale = (double) longSide / Math.max(w, h);
            if (scale > 1) scale = 1;
            int tw = Math.max(1, (int) Math.round(w * scale)), th = Math.max(1, (int) Math.round(h * scale));
            BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, tw, th, null); g.dispose();
            return out;
        }
        private String suggestName() {
            if (openedLimgFile != null) return stripExt(openedLimgFile.getName());
            if (sourceFile != null) return stripExt(sourceFile.getName());
            return "limg_image";
        }
        private void showError(String title, Exception ex) {
            ex.printStackTrace();
            JOptionPane.showMessageDialog(frame, title + "\n" + ex.getMessage(), "Ошибка", JOptionPane.ERROR_MESSAGE);
        }
    }
}
