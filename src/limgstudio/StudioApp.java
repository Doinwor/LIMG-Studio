package limgstudio;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class StudioApp {
    private final JFrame frame;
    private final MainPanel panel;
    private File openedArgFile = null;
    public StudioApp(String[] args) {
        frame = new JFrame("LIMG Studio v3  •  v" + Updater.APP_VERSION);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(1000, 700));
        frame.setSize(1240, 820);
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
        InputMap im = panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW); ActionMap am = panel.getActionMap();
        bind(im,am,"control O","open",()->panel.openLimg());
        bind(im,am,"control S","save",()->panel.saveLimg());
        bind(im,am,"control E","export",()->panel.exportPng());
        bind(im,am,"control ENTER","start",()->panel.startConversion());
        bind(im,am,"ESCAPE","home",()->panel.showHome());
    }
    private void bind(InputMap im, ActionMap am, String key, String name, Runnable r){ im.put(KeyStroke.getKeyStroke(key),name); am.put(name,new AbstractAction(){public void actionPerformed(ActionEvent e){r.run();}}); }
    public void show(){ frame.setVisible(true); }
    private static void setAppIcon(JFrame frame){
        try {
            java.net.URL url = StudioApp.class.getResource("/assets/limg-icon.png");
            if (url != null) { frame.setIconImage(ImageIO.read(url)); return; }
            File f = new File(MainPanel.appDirStatic(), "assets/limg-icon.png");
            if (f.exists()) frame.setIconImage(ImageIO.read(f));
        } catch(Exception ignored){}
    }
    public static void main(String[] args){
        if (args != null && args.length > 0 && "--setup".equals(args[0])) { Installer.openWizard(null); return; }
        if (args != null && args.length >= 2 && "--uninstall".equals(args[0])) { Installer.uninstall(new File(args[1])); return; }
        if (args != null && args.length > 0 && "--install-format".equals(args[0])) { Installer.openWizard(null); return; }
        SwingUtilities.invokeLater(() -> { try{ UIManager.setLookAndFeel("com.sun.java.swing.plaf.nimbus.NimbusLookAndFeel"); }catch(Exception ignored){ try{ UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }catch(Exception ignored2){} } new StudioApp(args).show(); });
    }

    static final class MainPanel extends JPanel {
        final JFrame frame;
        final CardLayout cards = new CardLayout();
        final JPanel root = new JPanel(cards);
        File sourceFile=null; BufferedImage sourceImage=null; BufferedImage sourceForCompare=null;
        Object viewImage=null; BufferedImage viewRender=null; BufferedImage previewRender=null; volatile LimgV3Image workingV3=null;
        double zoom=1.0, panX=0, panY=0; Point lastDrag=null; boolean showOriginalCompare=false;
        volatile int outBytes=0; volatile double similarity=0; final AtomicBoolean stopFlag=new AtomicBoolean(false); long convStartMs=0,convEndMs=0;
        String status="Готово";
        File openedLimgFile = null;
        final JComboBox<String> cbMode = new JComboBox<String>(new String[]{"АВТО (рекомендуется)","Ручной"});
        final JCheckBox cbMin = new JCheckBox("Минимальный размер (ультра-сжатие)");
        final JComboBox<String> cbTarget = new JComboBox<String>(new String[]{"10 KB","20 KB","35 KB","60 KB","100 KB","150 KB"});
        final JComboBox<String> cbQuality = new JComboBox<String>(new String[]{"Быстро","Среднее","Высокое","Ультра"});
        final JComboBox<String> cbPalette = new JComboBox<String>(new String[]{"АВТО (полный цвет)","МОНОХРОМ","RGB / простые цвета","РЕТРО 16 цветов"});
        final JCheckBox cbWatermark = new JCheckBox("Водяной знак 6px", true);
        final JLabel lblSource = new JLabel("Источник: не выбран");
        final JLabel lblInfo = new JLabel("Откройте фото и нажмите \"Конвертировать\".");
        final JProgressBar progress = new JProgressBar(0,100);
        final JButton btnConvert = new JButton("Конвертировать в .LIMG");
        final JButton btnStop = new JButton("Стоп");
        ImageIcon limgIcon = loadIcon();
        // gallery
        final DefaultListModel<File> galleryModel = new DefaultListModel<File>();
        final JList<File> galleryList = new JList<File>(galleryModel);
        final JLabel galleryPreview = new JLabel("", SwingConstants.CENTER);
        final JLabel galleryInfo = new JLabel("Выберите папку с .limg файлами");
        File galleryFolder = null;

        MainPanel(JFrame frame){
            this.frame=frame; setLayout(new BorderLayout(0,0)); setBackground(new Color(236,240,245));
            add(buildToolbar(), BorderLayout.NORTH);
            root.add(buildHome(), "home");
            root.add(buildConverter(), "convert");
            root.add(buildViewer(), "viewer");
            root.add(buildViewerHome(), "viewerHome");
            root.add(buildGallery(), "gallery");
            add(root, BorderLayout.CENTER);
            add(buildStatus(), BorderLayout.SOUTH);
            cbTarget.setSelectedIndex(3); cbQuality.setSelectedIndex(2);
            cards.show(root, "home");
        }

        private ImageIcon loadIcon(){
            try {
                java.net.URL url = StudioApp.class.getResource("/assets/limg-icon.png");
                if (url != null) { Image img = ImageIO.read(url).getScaledInstance(96,96,Image.SCALE_SMOOTH); return new ImageIcon(img); }
                File f = new File(appDir(), "assets/limg-icon.png");
                if (f.exists()) { Image img = ImageIO.read(f).getScaledInstance(96,96,Image.SCALE_SMOOTH); return new ImageIcon(img); }
            } catch(Exception ignored){}
            return null;
        }

        JMenuBar buildMenuBar(){
            JMenuBar mb=new JMenuBar();
            JMenu file=new JMenu("Файл");
            JMenuItem home=new JMenuItem("Главное меню"); home.addActionListener(e->showHome());
            JMenuItem o1=new JMenuItem("Открыть фото..."); o1.addActionListener(e->chooseSourceImage());
            JMenuItem o2=new JMenuItem("Открыть .LIMG..."); o2.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK)); o2.addActionListener(e->openLimg());
            JMenuItem s1=new JMenuItem("Сохранить .LIMG..."); s1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK)); s1.addActionListener(e->saveLimg());
            JMenuItem e1=new JMenuItem("Экспорт PNG..."); e1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK)); e1.addActionListener(e->exportPng());
            JMenuItem ex=new JMenuItem("Выход"); ex.addActionListener(e->System.exit(0));
            file.add(home); file.addSeparator(); file.add(o1); file.add(o2); file.addSeparator(); file.add(s1); file.add(e1); file.addSeparator(); file.add(ex);
            JMenu tools=new JMenu("Установка");
            JMenuItem setup=new JMenuItem("Установить / обновить LIMG Studio..."); setup.addActionListener(e->installFormat());
            JMenuItem uninstall=new JMenuItem("Удалить LIMG Studio..."); uninstall.addActionListener(e->uninstallApp());
            JMenuItem upd=new JMenuItem("Проверить обновления..."); upd.addActionListener(e->checkUpdatesManual());
            JMenuItem about=new JMenuItem("О программе"); about.addActionListener(e->showAbout());
            tools.add(setup); tools.add(uninstall); tools.addSeparator(); tools.add(upd); tools.add(about);
            JMenu view=new JMenu("Вид");
            JMenuItem z1=new JMenuItem("Увеличить"); z1.addActionListener(e->{zoom*=1.2; repaint();});
            JMenuItem z2=new JMenuItem("Уменьшить"); z2.addActionListener(e->{zoom/=1.2; repaint();});
            JMenuItem z3=new JMenuItem("Вписать"); z3.addActionListener(e->{zoom=1; panX=0; panY=0; repaint();});
            JMenuItem cmp=new JMenuItem("Сравнить с оригиналом"); cmp.addActionListener(e->{showOriginalCompare=!showOriginalCompare; repaint();});
            view.add(z1); view.add(z2); view.add(z3); view.addSeparator(); view.add(cmp);
            mb.add(file); mb.add(tools); mb.add(view); return mb;
        }

        private JComponent buildToolbar(){
            JPanel tb = new JPanel(new FlowLayout(FlowLayout.LEFT,8,6));
            tb.setBackground(new Color(243,246,250));
            tb.setBorder(new CompoundBorder(new MatteBorder(0,0,1,0,new Color(200,208,220)), new EmptyBorder(2,6,2,6)));
            if (limgIcon != null) {
                Image small = ((ImageIcon)limgIcon).getImage().getScaledInstance(20,20,Image.SCALE_SMOOTH);
                JLabel logo = new JLabel(new ImageIcon(small));
                logo.setToolTipText("LIMG Studio");
                tb.add(logo);
            }
            JLabel brand = new JLabel("LIMG Studio");
            brand.setFont(new Font("Segoe UI", Font.BOLD, 13));
            brand.setForeground(new Color(40,70,110));
            tb.add(brand);
            JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
            sep.setPreferredSize(new Dimension(2, 22));
            tb.add(sep);
            tb.add(toolBtn("Главная",()->showHome()));
            tb.add(toolBtn("Открыть фото",()->chooseSourceImage()));
            tb.add(toolBtn("Открыть .LIMG",()->openLimg()));
            tb.add(toolBtn("Сохранить .LIMG",()->saveLimg()));
            tb.add(toolBtn("Экспорт PNG",()->exportPng()));
            return tb;
        }
        private JButton toolBtn(String text,Runnable r){ JButton b=new JButton(text); b.addActionListener(e->r.run()); return b; }

        private JComponent buildHome(){
            JPanel home = new JPanel(new BorderLayout());
            home.setBackground(new Color(232,238,246));
            JPanel header = new JPanel(); header.setOpaque(false); header.setLayout(new BoxLayout(header,BoxLayout.Y_AXIS)); header.setBorder(new EmptyBorder(30,30,10,30));
            JLabel title = new JLabel("LIMG Studio"); title.setFont(new Font("Segoe UI", Font.BOLD, 34)); title.setAlignmentX(0);
            JLabel sub = new JLabel("Выберите действие"); sub.setFont(new Font("Segoe UI", Font.PLAIN, 16)); sub.setForeground(new Color(70,85,105)); sub.setAlignmentX(0);
            header.add(title); header.add(Box.createVerticalStrut(6)); header.add(sub);
            home.add(header, BorderLayout.NORTH);

            JPanel cardsP = new JPanel(new GridLayout(1,3,24,24)); cardsP.setOpaque(false); cardsP.setBorder(new EmptyBorder(20,30,30,30));
            cardsP.add(actionCard("Перевод картинки в наш формат", "Открыть фото и конвертировать в .LIMG", limgIcon, ()->{ cards.show(root,"convert"); chooseSourceImage(); }));
            cardsP.add(actionCard("Вьювер .LIMG", "Открыть один файл или картотеку (папку/флешку)", magnifierIcon(), ()->showViewerHome()));
            cardsP.add(actionCard("Установка и формат .LIMG", "Установить студию на компьютер, Java и формат .LIMG", gearIcon(), ()->installFormat()));
            home.add(cardsP, BorderLayout.CENTER);

            JLabel foot = new JLabel("Формат: .limg (LIMG v3 Hybrid)  •  Версия " + Updater.APP_VERSION + "  •  Windows 7-11 (32/64-bit)");
            foot.setBorder(new EmptyBorder(0,30,20,30)); foot.setForeground(new Color(70,85,105)); home.add(foot, BorderLayout.SOUTH);
            return home;
        }

        private JPanel actionCard(String title, String text, Icon icon, Runnable action){
            JButton b = new JButton();
            b.setLayout(new BorderLayout());
            b.setHorizontalAlignment(SwingConstants.CENTER);
            b.setBackground(new Color(248,250,253));
            b.setBorder(new CompoundBorder(new LineBorder(new Color(190,200,215),1,true), new EmptyBorder(24,24,24,24)));
            JLabel ic = new JLabel(icon); ic.setHorizontalAlignment(SwingConstants.CENTER);
            JLabel t = new JLabel("<html><div style='text-align:center'><b>"+escape(title)+"</b><br><br><span style='color:#556170'>"+escape(text)+"</span></div></html>");
            t.setHorizontalAlignment(SwingConstants.CENTER); t.setFont(new Font("Segoe UI", Font.PLAIN, 14));
            b.add(ic, BorderLayout.NORTH); b.add(t, BorderLayout.CENTER);
            b.addActionListener(e->action.run());
            return wrapCard(b);
        }
        private JPanel wrapCard(JButton b){ JPanel p=new JPanel(new BorderLayout()); p.setOpaque(false); p.add(b,BorderLayout.CENTER); return p; }
        private String escape(String s){ return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"); }

        private Icon magnifierIcon(){
            return new Icon(){ public int getIconWidth(){return 96;} public int getIconHeight(){return 96;} public void paintIcon(Component c,Graphics g0,int x,int y){ Graphics2D g=(Graphics2D)g0; g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(new Color(245,248,252)); g.fillRoundRect(x+10,y+8,58,72,8,8); g.setColor(new Color(140,160,190)); g.drawRoundRect(x+10,y+8,58,72,8,8); g.setColor(new Color(90,140,200)); g.fillRect(x+18,y+20,30,4); g.fillRect(x+18,y+30,22,4); g.fillRect(x+18,y+40,26,4); g.setStroke(new BasicStroke(6f)); g.setColor(new Color(70,110,160)); g.drawOval(x+38,y+38,34,34); g.drawLine(x+67,y+67,x+84,y+84); }};
        }
        private Icon gearIcon(){
            return new Icon(){ public int getIconWidth(){return 96;} public int getIconHeight(){return 96;} public void paintIcon(Component c,Graphics g0,int x,int y){ Graphics2D g=(Graphics2D)g0; g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(new Color(120,140,165)); for(int i=0;i<8;i++){ double a=Math.PI*2*i/8; int cx=x+48+(int)(Math.cos(a)*22); int cy=y+48+(int)(Math.sin(a)*22); g.fillRoundRect(cx-8,cy-8,16,16,4,4);} g.fillOval(x+26,y+26,44,44); g.setColor(new Color(236,240,245)); g.fillOval(x+38,y+38,20,20); g.setColor(new Color(90,140,200)); g.fillRoundRect(x+52,y+58,28,22,6,6); g.setColor(Color.WHITE); g.setFont(new Font("Segoe UI",Font.BOLD,14)); g.drawString("L",x+61,y+74); }};
        }

        private JComponent buildViewerHome(){
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(232,238,246));
            JPanel header = new JPanel(); header.setOpaque(false); header.setLayout(new BoxLayout(header,BoxLayout.Y_AXIS)); header.setBorder(new EmptyBorder(26,30,10,30));
            JLabel title = new JLabel("Вьювер .LIMG"); title.setFont(new Font("Segoe UI", Font.BOLD, 30)); title.setAlignmentX(0);
            JLabel sub = new JLabel("Выберите, как открыть изображения"); sub.setFont(new Font("Segoe UI", Font.PLAIN, 15)); sub.setForeground(new Color(70,85,105)); sub.setAlignmentX(0);
            header.add(title); header.add(Box.createVerticalStrut(6)); header.add(sub);
            p.add(header, BorderLayout.NORTH);
            JPanel cardsP = new JPanel(new GridLayout(1,2,24,24)); cardsP.setOpaque(false); cardsP.setBorder(new EmptyBorder(20,30,30,30));
            cardsP.add(actionCard("Открыть один .LIMG", "Выбрать один файл .limg и открыть его в просмотрщике", magnifierIcon(), ()->{ cards.show(root,"viewer"); openLimg(); }));
            cardsP.add(actionCard("Открыть картотеку", "Выбрать папку/флешку с .limg файлами и смотреть все подряд", galleryIcon(), ()->openGalleryFolder()));
            p.add(cardsP, BorderLayout.CENTER);
            JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEFT,10,10)); bottom.setOpaque(false);
            JButton back = new JButton("Назад в меню"); back.addActionListener(e->showHome()); bottom.add(back);
            p.add(bottom, BorderLayout.SOUTH);
            return p;
        }

        private Icon galleryIcon(){
            return new Icon(){ public int getIconWidth(){return 96;} public int getIconHeight(){return 96;} public void paintIcon(Component c,Graphics g0,int x,int y){ Graphics2D g=(Graphics2D)g0; g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(new Color(245,248,252)); g.fillRoundRect(x+6,y+16,36,30,4,4); g.fillRoundRect(x+48,y+16,36,30,4,4); g.fillRoundRect(x+6,y+52,36,30,4,4); g.fillRoundRect(x+48,y+52,36,30,4,4);
                g.setColor(new Color(140,160,190)); g.drawRoundRect(x+6,y+16,36,30,4,4); g.drawRoundRect(x+48,y+16,36,30,4,4); g.drawRoundRect(x+6,y+52,36,30,4,4); g.drawRoundRect(x+48,y+52,36,30,4,4);
                g.setColor(new Color(120,170,120)); g.fillOval(x+12,y+30,10,10); g.fillRect(x+10,y+38,28,6);
                g.setColor(new Color(120,150,210)); g.fillOval(x+54,y+30,10,10); g.fillRect(x+52,y+38,28,6);
                g.setColor(new Color(210,150,120)); g.fillOval(x+12,y+66,10,10); g.fillRect(x+10,y+74,28,6);
                g.setColor(new Color(170,130,200)); g.fillOval(x+54,y+66,10,10); g.fillRect(x+52,y+74,28,6);
            }};
        }

        private JComponent buildGallery(){
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(236,240,245));
            JPanel top = new JPanel(new BorderLayout(10,0)); top.setBackground(new Color(240,244,248)); top.setBorder(new CompoundBorder(new MatteBorder(0,0,1,0,new Color(200,208,220)), new EmptyBorder(8,10,8,10)));
            JPanel leftBtns = new JPanel(new FlowLayout(FlowLayout.LEFT,8,0)); leftBtns.setOpaque(false);
            leftBtns.add(toolBtn("Назад",()->showViewerHome()));
            leftBtns.add(toolBtn("Выбрать папку/флешку",()->openGalleryFolder()));
            leftBtns.add(toolBtn("Открыть выбранный",()->openSelectedGalleryItem()));
            leftBtns.add(toolBtn("Обновить",()->{ if(galleryFolder!=null) loadGallery(galleryFolder); }));
            top.add(leftBtns, BorderLayout.WEST);
            galleryInfo.setFont(new Font("Segoe UI", Font.PLAIN, 12));
            top.add(galleryInfo, BorderLayout.CENTER);
            p.add(top, BorderLayout.NORTH);

            galleryList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            galleryList.setBackground(new Color(250,252,255));
            galleryList.setFixedCellHeight(56);
            galleryList.setCellRenderer(new DefaultListCellRenderer(){
                public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean isSelected,boolean cellHasFocus){
                    JLabel l=(JLabel)super.getListCellRendererComponent(list,value,index,isSelected,cellHasFocus);
                    if (value instanceof File){
                        File f=(File)value;
                        l.setText("<html><b>"+escapeHtmlSimple(f.getName())+"</b><br><span style='color:#667788'>"+String.format("%.1f KB", f.length()/1024.0)+"</span></html>");
                        l.setIcon(fileIcon(f));
                        l.setBorder(new EmptyBorder(4,8,4,8));
                    }
                    return l;
                }
            });
            galleryList.addListSelectionListener(e->{ if(!e.getValueIsAdjusting()) previewSelectedGalleryItem(); });
            galleryList.addMouseListener(new java.awt.event.MouseAdapter(){ public void mouseClicked(java.awt.event.MouseEvent e){ if(e.getClickCount()==2) openSelectedGalleryItem(); } });

            JScrollPane listScroll = new JScrollPane(galleryList);
            listScroll.setPreferredSize(new Dimension(360, 100));
            listScroll.setBorder(new MatteBorder(0,0,0,1,new Color(200,208,220)));

            galleryPreview.setVerticalTextPosition(SwingConstants.BOTTOM);
            galleryPreview.setHorizontalTextPosition(SwingConstants.CENTER);
            galleryPreview.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            galleryPreview.setForeground(new Color(70,85,105));
            JPanel previewWrap = new JPanel(new BorderLayout());
            previewWrap.setBackground(new Color(214,222,232));
            previewWrap.add(galleryPreview, BorderLayout.CENTER);
            JLabel hint = new JLabel("Двойной клик по файлу — открыть в просмотрщике");
            hint.setBorder(new EmptyBorder(8,10,8,10)); hint.setForeground(new Color(80,95,115));
            previewWrap.add(hint, BorderLayout.SOUTH);

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, previewWrap);
            split.setDividerLocation(360);
            split.setBorder(null);
            p.add(split, BorderLayout.CENTER);
            return p;
        }

        private Icon fileIcon(File f){
            return new Icon(){ public int getIconWidth(){return 36;} public int getIconHeight(){return 36;} public void paintIcon(Component c,Graphics g0,int x,int y){ Graphics2D g=(Graphics2D)g0; g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(new Color(240,246,252)); g.fillRoundRect(x+4,y+2,28,32,4,4); g.setColor(new Color(130,160,200)); g.drawRoundRect(x+4,y+2,28,32,4,4); g.setColor(new Color(80,140,210)); g.setFont(new Font("Segoe UI",Font.BOLD,8)); g.drawString("LIMG",x+7,y+22); }};
        }
        private static String escapeHtmlSimple(String s){ return s==null?"":s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"); }

        void showViewerHome(){ cards.show(root,"viewerHome"); status="Вьювер .LIMG"; repaint(); }

        void openGalleryFolder(){
            JFileChooser fc = new JFileChooser(galleryFolder != null ? galleryFolder : (sourceFile!=null?sourceFile.getParentFile():new File(System.getProperty("user.home"))));
            fc.setDialogTitle("Выберите папку или флешку с .limg файлами");
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setAcceptAllFileFilterUsed(false);
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                loadGallery(fc.getSelectedFile());
            }
        }

        void loadGallery(File folder){
            galleryFolder = folder;
            galleryModel.clear();
            galleryPreview.setIcon(null);
            galleryPreview.setText("Загрузка...");
            galleryInfo.setText("Папка: " + folder.getAbsolutePath());
            cards.show(root, "gallery");
            final File dir = folder;
            Thread t = new Thread(() -> {
                File[] files = dir.listFiles((d,n)->n.toLowerCase().endsWith(".limg"));
                if (files == null) files = new File[0];
                java.util.Arrays.sort(files, (a,b)->a.getName().compareToIgnoreCase(b.getName()));
                final File[] ff = files;
                SwingUtilities.invokeLater(() -> {
                    galleryModel.clear();
                    for (File f : ff) galleryModel.addElement(f);
                    galleryInfo.setText("Папка: " + dir.getAbsolutePath() + "   |   .limg файлов: " + ff.length);
                    if (ff.length == 0) {
                        galleryPreview.setIcon(null);
                        galleryPreview.setText("В этой папке нет .limg файлов");
                    } else {
                        galleryList.setSelectedIndex(0);
                    }
                    status = "Картотека открыта";
                    repaint();
                });
            }, "limg-gallery-scan");
            t.setDaemon(true);
            t.start();
        }

        private void previewSelectedGalleryItem(){
            File f = galleryList.getSelectedValue();
            if (f == null) return;
            galleryPreview.setIcon(null);
            galleryPreview.setText("Загрузка превью...\n" + f.getName());
            final File file = f;
            Thread t = new Thread(() -> {
                try {
                    Object img = LimgIO.readAny(file);
                    int[] ps = previewSize(getW(img), getH(img));
                    int tw = Math.min(ps[0], 900);
                    int th = Math.min(ps[1], 700);
                    BufferedImage rendered = renderAny(img, tw, th);
                    final ImageIcon icon = new ImageIcon(rendered);
                    final String meta = f.getName() + "  (" + getW(img) + "x" + getH(img) + ", " + String.format("%.1f KB", f.length()/1024.0) + ")";
                    SwingUtilities.invokeLater(() -> {
                        if (galleryList.getSelectedValue() == file) {
                            galleryPreview.setText(meta);
                            galleryPreview.setIcon(icon);
                        }
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        if (galleryList.getSelectedValue() == file) {
                            galleryPreview.setIcon(null);
                            galleryPreview.setText("Ошибка: " + ex.getMessage());
                        }
                    });
                }
            }, "limg-gallery-preview");
            t.setDaemon(true);
            t.start();
        }

        void openSelectedGalleryItem(){
            File f = galleryList.getSelectedValue();
            if (f == null) { JOptionPane.showMessageDialog(frame, "Выберите файл в списке."); return; }
            openLimgFile(f);
        }

        private JComponent buildConverter(){
            JPanel p = new JPanel(new BorderLayout(0,0)); p.setBackground(new Color(236,240,245));
            p.add(buildLeft(), BorderLayout.WEST);
            JPanel center = new JPanel(new BorderLayout()); center.setBackground(new Color(214,222,232));
            JPanel top = new JPanel(new BorderLayout()); top.setBackground(new Color(240,244,248)); top.setBorder(new CompoundBorder(new MatteBorder(0,0,1,0,new Color(205,212,222)), new EmptyBorder(8,12,8,12)));
            lblInfo.setFont(new Font("Segoe UI", Font.PLAIN, 13)); top.add(lblInfo, BorderLayout.CENTER); center.add(top, BorderLayout.NORTH);
            center.add(new PreviewCanvas(), BorderLayout.CENTER);
            p.add(center, BorderLayout.CENTER);
            return p;
        }
        private JComponent buildViewer(){
            JPanel p = new JPanel(new BorderLayout()); p.setBackground(new Color(214,222,232));
            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT,8,8)); top.setBackground(new Color(240,244,248)); top.setBorder(new MatteBorder(0,0,1,0,new Color(205,212,222)));
            top.add(toolBtn("Картотека",()->{ if(galleryFolder!=null) { cards.show(root,"gallery"); status="Картотека"; repaint(); } else showViewerHome(); }));
            top.add(toolBtn("Открыть .LIMG",()->openLimg()));
            top.add(toolBtn("Экспорт PNG",()->exportPng()));
            top.add(toolBtn("Вписать",()->{zoom=1;panX=0;panY=0;repaint();}));
            top.add(toolBtn("Сравнить",()->{showOriginalCompare=!showOriginalCompare; repaint();}));
            top.add(new JLabel("  Колесо — зум, ЛКМ — перемещение"));
            p.add(top, BorderLayout.NORTH); p.add(new PreviewCanvas(), BorderLayout.CENTER); return p;
        }
        private JComponent buildLeft(){
            JPanel left = new JPanel(); left.setLayout(new BoxLayout(left,BoxLayout.Y_AXIS)); left.setBackground(new Color(246,248,251));
            left.setBorder(new CompoundBorder(new MatteBorder(0,0,0,1,new Color(205,212,222)), new EmptyBorder(14,14,14,14))); left.setPreferredSize(new Dimension(320,100));
            JLabel title = new JLabel("Конвертация в .LIMG"); title.setFont(new Font("Segoe UI", Font.BOLD, 20)); title.setAlignmentX(0);
            JLabel sub = new JLabel("<html><div style='color:#5a6675'>Формат v3 Hybrid: красиво и малый размер</div></html>"); sub.setAlignmentX(0);
            left.add(title); left.add(Box.createVerticalStrut(4)); left.add(sub); left.add(Box.createVerticalStrut(14));
            left.add(groupLabel("Источник")); lblSource.setAlignmentX(0); lblSource.setFont(new Font("Segoe UI", Font.PLAIN, 12)); left.add(lblSource); left.add(Box.createVerticalStrut(6));
            JButton bPick = new JButton("Выбрать фото..."); bPick.setAlignmentX(0); bPick.addActionListener(e->chooseSourceImage()); left.add(bPick); left.add(Box.createVerticalStrut(6));
            JButton bBatch = new JButton("Пакетная конвертация..."); bBatch.setAlignmentX(0); bBatch.addActionListener(e->batchConvert()); left.add(bBatch); left.add(Box.createVerticalStrut(14));
            left.add(groupLabel("Настройки качества/размера")); left.add(field("Режим", cbMode));
            cbMin.setAlignmentX(0); cbMin.setBackground(left.getBackground()); cbMin.setFont(new Font("Segoe UI", Font.PLAIN, 12)); left.add(cbMin); left.add(Box.createVerticalStrut(6));
            left.add(field("Целевой размер", cbTarget)); left.add(field("Качество", cbQuality)); left.add(field("Цвета", cbPalette));
            cbWatermark.setAlignmentX(0); cbWatermark.setBackground(left.getBackground()); cbWatermark.setFont(new Font("Segoe UI", Font.PLAIN, 12)); left.add(cbWatermark);
            left.add(Box.createVerticalStrut(16)); btnConvert.setAlignmentX(0); btnConvert.setFont(new Font("Segoe UI", Font.BOLD, 13)); btnConvert.addActionListener(e->startConversion());
            btnStop.setAlignmentX(0); btnStop.addActionListener(e->{stopFlag.set(true); status="Остановка..."; repaint();}); left.add(btnConvert); left.add(Box.createVerticalStrut(8)); left.add(btnStop); left.add(Box.createVerticalStrut(16));
            JPanel note = new JPanel(); note.setLayout(new BoxLayout(note,BoxLayout.Y_AXIS)); note.setBackground(new Color(255,252,235)); note.setBorder(new CompoundBorder(new LineBorder(new Color(230,220,170)), new EmptyBorder(10,10,10,10))); note.setAlignmentX(0);
            JLabel n = new JLabel("<html><div style='color:#5a5330'><b>Совет:</b><br>АВТО + Высокое/Ультра + 60-100 KB.<br>Мин. размер — для самого маленького файла.<br>МОНОХРОМ / RGB / РЕТРО 16 — стиль.</div></html>"); n.setFont(new Font("Segoe UI", Font.PLAIN, 12)); n.setAlignmentX(0); note.add(n); left.add(note); left.add(Box.createVerticalGlue());
            return left;
        }
        private JLabel groupLabel(String t){ JLabel l=new JLabel(t); l.setFont(new Font("Segoe UI", Font.BOLD, 13)); l.setForeground(new Color(45,70,110)); l.setAlignmentX(0); l.setBorder(new EmptyBorder(0,0,6,0)); return l; }
        private JComponent field(String label, JComponent comp){ JPanel p=new JPanel(new BorderLayout(0,3)); p.setOpaque(false); p.setAlignmentX(0); p.setMaximumSize(new Dimension(320,54)); JLabel l=new JLabel(label); l.setFont(new Font("Segoe UI", Font.PLAIN, 12)); p.add(l, BorderLayout.NORTH); p.add(comp, BorderLayout.CENTER); p.setBorder(new EmptyBorder(0,0,8,0)); return p; }
        private JComponent buildStatus(){ JPanel s = new JPanel(new BorderLayout(10,0)); s.setBackground(new Color(243,246,250)); s.setBorder(new CompoundBorder(new MatteBorder(1,0,0,0,new Color(200,208,220)), new EmptyBorder(6,10,6,10))); progress.setStringPainted(true); progress.setPreferredSize(new Dimension(260,18)); progress.setValue(0); JLabel st = new JLabel("Статус: ") { public void paintComponent(Graphics g){ setText("Статус: "+status); super.paintComponent(g);} }; st.setFont(new Font("Segoe UI", Font.PLAIN, 12)); s.add(st, BorderLayout.CENTER); s.add(progress, BorderLayout.EAST); return s; }

        class PreviewCanvas extends JPanel {
            PreviewCanvas(){ setBackground(new Color(214,222,232)); MouseAdapter ma=new MouseAdapter(){ public void mousePressed(MouseEvent e){ lastDrag=e.getPoint(); } public void mouseDragged(MouseEvent e){ if(lastDrag!=null){ panX+=e.getX()-lastDrag.x; panY+=e.getY()-lastDrag.y; lastDrag=e.getPoint(); repaint(); } } public void mouseReleased(MouseEvent e){ lastDrag=null; } public void mouseWheelMoved(MouseWheelEvent e){ double f=e.getWheelRotation()<0?1.12:0.9; zoom*=f; if(zoom<0.1)zoom=0.1; if(zoom>30)zoom=30; repaint(); } }; addMouseListener(ma); addMouseMotionListener(ma); addMouseWheelListener(ma); }
            protected void paintComponent(Graphics g0){ super.paintComponent(g0); Graphics2D g=(Graphics2D)g0.create(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int W=getWidth(), H=getHeight(); int s=14; for(int y=0;y<H;y+=s) for(int x=0;x<W;x+=s){ g.setColor(((x/s+y/s)%2==0)?new Color(210,218,228):new Color(198,208,220)); g.fillRect(x,y,s,s);} 
                BufferedImage toShow = (showOriginalCompare && sourceForCompare!=null) ? sourceForCompare : (viewRender!=null?viewRender:previewRender); if (toShow==null && sourceImage!=null) toShow = sourceImage;
                if (toShow!=null){ int iw=toShow.getWidth(), ih=toShow.getHeight(); double base=Math.min((double)(W-40)/iw, (double)(H-40)/ih); double sc=base*zoom; int dw=(int)Math.round(iw*sc), dh=(int)Math.round(ih*sc); int dx=(W-dw)/2+(int)panX; int dy=(H-dh)/2+(int)panY; g.setColor(new Color(0,0,0,35)); g.fillRoundRect(dx+6,dy+6,dw,dh,6,6); g.drawImage(toShow,dx,dy,dw,dh,null); g.setColor(new Color(120,130,145)); g.drawRect(dx,dy,dw,dh); }
                else { g.setColor(new Color(90,100,115)); g.setFont(new Font("Segoe UI", Font.PLAIN, 20)); String msg="Откройте фото или .LIMG файл"; FontMetrics fm=g.getFontMetrics(); g.drawString(msg,(W-fm.stringWidth(msg))/2,H/2); }
                g.dispose(); }
        }

        void showHome(){ cards.show(root,"home"); status="Главное меню"; repaint(); }
        void chooseSourceImage(){ JFileChooser fc=new JFileChooser(); fc.setDialogTitle("Выберите фото"); fc.setFileFilter(new FileNameExtensionFilter("Изображения (JPG, PNG, BMP, WEBP)", "jpg","jpeg","png","bmp","webp")); if(fc.showOpenDialog(frame)==JFileChooser.APPROVE_OPTION){ try{ File f=fc.getSelectedFile(); BufferedImage img=ImageIO.read(f); if(img==null) throw new IllegalArgumentException("Не удалось прочитать изображение"); sourceFile=f; sourceImage=img; sourceForCompare=img; viewImage=null; viewRender=null; previewRender=null; zoom=1; panX=0; panY=0; lblSource.setText("Источник: "+f.getName()+" ("+img.getWidth()+"x"+img.getHeight()+")"); cards.show(root,"convert"); updateInfo(); status="Фото загружено"; repaint(); }catch(Exception ex){ showError("Ошибка загрузки",ex);} } }
        void openLimg(){ JFileChooser fc=new JFileChooser(); fc.setDialogTitle("Открыть .limg"); fc.setFileFilter(new FileNameExtensionFilter("LIMG image (*.limg)", "limg")); if(fc.showOpenDialog(frame)==JFileChooser.APPROVE_OPTION){ openLimgFile(fc.getSelectedFile()); } }
        void openLimgFile(File file){ try{ Object img=LimgIO.readAny(file); viewImage=img; int[] ps=previewSize(getW(img),getH(img)); previewRender=renderAny(img,ps[0],ps[1]); viewRender=previewRender; zoom=1; panX=0; panY=0; showOriginalCompare=false; openedLimgFile = file; cards.show(root,"viewer"); status="Открыт .limg"; updateInfo(); repaint(); }catch(Exception ex){ showError("Ошибка открытия",ex);} }
        void saveLimg(){ Object img = (workingV3!=null?workingV3:viewImage); if(img==null){ JOptionPane.showMessageDialog(frame,"Нет изображения для сохранения."); return; } JFileChooser fc=new JFileChooser(); fc.setSelectedFile(new File(suggestName()+".limg")); fc.setFileFilter(new FileNameExtensionFilter("LIMG image (*.limg)", "limg")); if(fc.showSaveDialog(frame)==JFileChooser.APPROVE_OPTION){ try{ File f=fc.getSelectedFile(); if(!f.getName().toLowerCase().endsWith(".limg")) f=new File(f.getParentFile(),f.getName()+".limg"); if(img instanceof LimgV3Image) LimgV3IO.write((LimgV3Image)img,f); else if(img instanceof LimgV2Image) LimgV2IO.write((LimgV2Image)img,f); else { JOptionPane.showMessageDialog(frame,"Этот формат нельзя сохранить здесь."); return; } status="Сохранено: "+f.getName(); JOptionPane.showMessageDialog(frame,"Сохранено:\n"+f.getAbsolutePath()+"\nРазмер: "+String.format("%.1f KB",f.length()/1024.0)); }catch(Exception ex){ showError("Ошибка сохранения",ex);} } repaint(); }
        void exportPng(){ Object img=(viewImage!=null?viewImage:workingV3); if(img==null){ JOptionPane.showMessageDialog(frame,"Нет изображения для экспорта."); return; } int refW=getW(img), refH=getH(img); String[] options={"Оригинал ("+refW+"x"+refH+")","1080p","4K (3840)","Свое..."}; int choice=JOptionPane.showOptionDialog(frame,"Разрешение PNG","Экспорт PNG",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,options,options[0]); if(choice<0) return; int tw=refW,th=refH; if(choice==1){ th=1080; tw=Math.max(1,(int)Math.round((double)refW*1080.0/refH)); } else if(choice==2){ tw=3840; th=Math.max(1,(int)Math.round((double)refH*3840.0/refW)); } else if(choice==3){ String s=JOptionPane.showInputDialog(frame,"Ширина x Высота (например 1920x1080):", refW+"x"+refH); if(s==null) return; try{ String[] parts=s.toLowerCase().replace(" ","").split("x"); tw=Integer.parseInt(parts[0]); th=Integer.parseInt(parts[1]); }catch(Exception ex){ JOptionPane.showMessageDialog(frame,"Неверный формат"); return; } } JFileChooser fc=new JFileChooser(); fc.setSelectedFile(new File(suggestName()+"_"+tw+"x"+th+".png")); if(fc.showSaveDialog(frame)==JFileChooser.APPROVE_OPTION){ try{ File f=fc.getSelectedFile(); if(!f.getName().toLowerCase().endsWith(".png")) f=new File(f.getParentFile(),f.getName()+".png"); BufferedImage rendered=renderAny(img,tw,th); ImageIO.write(rendered,"png",f); status="PNG сохранен: "+f.getName(); JOptionPane.showMessageDialog(frame,"PNG сохранен:\n"+f.getAbsolutePath()); }catch(Exception ex){ showError("Ошибка экспорта",ex);} } repaint(); }

        void startConversion(){ if(sourceImage==null){ chooseSourceImage(); if(sourceImage==null) return; } LimgV3Encoder.Settings s=new LimgV3Encoder.Settings(); s.auto = cbMode.getSelectedIndex()==0; s.minimalSize = cbMin.isSelected(); s.targetKb = parseTarget((String)cbTarget.getSelectedItem()); s.detail = detailFromIndex(cbQuality.getSelectedIndex()); s.paletteMode = paletteFromIndex(cbPalette.getSelectedIndex()); s.watermark = cbWatermark.isSelected(); s.seed=12345L; stopFlag.set(false); outBytes=0; similarity=0; workingV3=null; previewRender=null; zoom=1; panX=0; panY=0; convStartMs=System.currentTimeMillis(); convEndMs=0; status="Конвертация..."; progress.setValue(10); updateInfo(); btnConvert.setEnabled(false); final BufferedImage src=sourceImage; Thread t=new Thread(()->{ try{ LimgV3Image result=LimgV3Encoder.encode(src,s,stopFlag,p->{ workingV3=p.image; outBytes=p.bytes; similarity=p.similarity; int[] ps=previewSize(p.image.refWidth,p.image.refHeight); previewRender=LimgV3Renderer.render(p.image, ps[0], ps[1]); SwingUtilities.invokeLater(()->{ progress.setValue(70); updateInfo(); repaint(); }); }); convEndMs=System.currentTimeMillis(); workingV3=result; outBytes=LimgV3IOBytes(result); similarity=similarityCalc(src,result); int[] ps=previewSize(result.refWidth,result.refHeight); previewRender=LimgV3Renderer.render(result, ps[0], ps[1]); viewImage=result; viewRender=previewRender; SwingUtilities.invokeLater(()->{ progress.setValue(100); status="Готово"; btnConvert.setEnabled(true); updateInfo(); repaint(); }); }catch(OutOfMemoryError oom){ SwingUtilities.invokeLater(()->{ status="Недостаточно памяти"; btnConvert.setEnabled(true); progress.setValue(0); JOptionPane.showMessageDialog(frame,"Недостаточно памяти для конвертации.\nНа 32-битной Windows закройте другие программы и/или используйте изображение меньшего размера.","Ошибка конвертации",JOptionPane.ERROR_MESSAGE); repaint(); }); }catch(Exception ex){ SwingUtilities.invokeLater(()->{ status="Ошибка"; btnConvert.setEnabled(true); progress.setValue(0); showError("Ошибка конвертации",ex); repaint(); }); } },"limg-v3"); t.setDaemon(true); t.start(); }

        void batchConvert(){
            JFileChooser fc = new JFileChooser(sourceFile != null ? sourceFile.getParentFile() : new File(System.getProperty("user.home")));
            fc.setDialogTitle("Выберите изображения для пакетной конвертации");
            fc.setMultiSelectionEnabled(true);
            fc.setFileSelectionMode(JFileChooser.FILES_ONLY);
            fc.setFileFilter(new FileNameExtensionFilter("Изображения (JPG, PNG, BMP, WEBP)", "jpg","jpeg","png","bmp","webp"));
            if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            File[] inputs = fc.getSelectedFiles();
            if (inputs == null || inputs.length == 0) return;

            JFileChooser outFc = new JFileChooser(inputs[0].getParentFile());
            outFc.setDialogTitle("Выберите папку для сохранения .limg файлов");
            outFc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            outFc.setAcceptAllFileFilterUsed(false);
            if (outFc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            final File outDir = outFc.getSelectedFile();
            if (outDir == null) return;

            final LimgV3Encoder.Settings s=new LimgV3Encoder.Settings();
            s.auto = cbMode.getSelectedIndex()==0;
            s.minimalSize = cbMin.isSelected();
            s.targetKb = parseTarget((String)cbTarget.getSelectedItem());
            s.detail = detailFromIndex(cbQuality.getSelectedIndex());
            s.paletteMode = paletteFromIndex(cbPalette.getSelectedIndex());
            s.watermark = cbWatermark.isSelected();
            s.seed=12345L;

            stopFlag.set(false);
            btnConvert.setEnabled(false);
            progress.setValue(0);
            status = "Пакетная конвертация...";
            cards.show(root, "convert");

            final File[] files = inputs;
            Thread t = new Thread(() -> {
                int ok = 0, fail = 0;
                StringBuilder errs = new StringBuilder();
                for (int i = 0; i < files.length; i++) {
                    if (stopFlag.get()) break;
                    final int idx = i;
                    final File in = files[i];
                    SwingUtilities.invokeLater(() -> {
                        progress.setValue((int)(idx * 100.0 / files.length));
                        status = "Пакет: " + (idx+1) + "/" + files.length + " — " + in.getName();
                        lblSource.setText("Источник: " + in.getName());
                        repaint();
                    });
                    try {
                        BufferedImage src = ImageIO.read(in);
                        if (src == null) throw new IllegalArgumentException("Не удалось прочитать изображение");
                        LimgV3Image result = LimgV3Encoder.encode(src, s, stopFlag, p -> {
                            SwingUtilities.invokeLater(() -> {
                                progress.setValue((int)((idx + 0.8) * 100.0 / files.length));
                                status = "Пакет: " + (idx+1) + "/" + files.length + " — " + in.getName();
                            });
                        });
                        String base = in.getName();
                        int dot = base.lastIndexOf('.');
                        if (dot > 0) base = base.substring(0, dot);
                        File out = new File(outDir, base + ".limg");
                        int n = 2;
                        while (out.exists()) { out = new File(outDir, base + "_" + n + ".limg"); n++; }
                        LimgV3IO.write(result, out);
                        ok++;
                    } catch (Exception ex) {
                        fail++;
                        if (errs.length() < 800) errs.append("\n").append(in.getName()).append(": ").append(ex.getMessage());
                    } catch (OutOfMemoryError oom) {
                        fail++;
                        if (errs.length() < 800) errs.append("\n").append(in.getName()).append(": недостаточно памяти");
                    }
                }
                final int fok = ok, ffail = fail; final String ferr = errs.toString();
                SwingUtilities.invokeLater(() -> {
                    btnConvert.setEnabled(true);
                    progress.setValue(100);
                    status = stopFlag.get() ? "Пакетная конвертация остановлена" : "Пакетная конвертация завершена";
                    String msg = "Готово: " + fok + " из " + files.length + "\nПапка: " + outDir.getAbsolutePath();
                    if (ffail > 0) msg += "\nОшибок: " + ffail + ferr;
                    JOptionPane.showMessageDialog(frame, msg, "Пакетная конвертация", ffail>0?JOptionPane.WARNING_MESSAGE:JOptionPane.INFORMATION_MESSAGE);
                    repaint();
                });
            }, "limg-batch-convert");
            t.setDaemon(true);
            t.start();
        }

        private void installFormat(){
            if (!Installer.isWindows()) {
                JOptionPane.showMessageDialog(frame, "Установка доступна только в Windows.", "LIMG Studio", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Installer.openWizard(frame);
        }

        private void checkUpdatesManual(){
            Updater.checkManual(frame, openedLimgFile);
        }

        private void showAbout(){
            JOptionPane.showMessageDialog(frame,
                    "LIMG Studio\n" +
                    "Версия: " + Updater.APP_VERSION + "\n\n" +
                    "Формат .limg создан для того, чтобы картинки весили намного меньше\n" +
                    "при приемлемом качестве.\n\n" +
                    "GitHub: https://github.com/Doinwor/LIMG-Studio\n" +
                    "Сайт: https://doinwor.github.io/LIMG-Studio/",
                    "О программе", JOptionPane.INFORMATION_MESSAGE);
        }

        private void uninstallApp(){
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
            File dir;
            if (installed != null && new File(installed).isDirectory()) dir = new File(installed);
            else dir = Installer.appDir();
            Installer.uninstall(dir);
        }

        private static int[] previewSize(int w, int h){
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

        static File appDirStatic(){ return appDir(); }
        private static File appDir(){
            try {
                File jar = new File(StudioApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                File dir = jar.isFile() ? jar.getParentFile() : jar;
                if (dir != null) {
                    if ("out".equalsIgnoreCase(dir.getName()) && dir.getParentFile() != null
                            && new File(dir.getParentFile(), "LIMGStudio.jar").exists()) {
                        return dir.getParentFile();
                    }
                    return dir;
                }
            } catch(Exception ignored) {}
            return new File(".").getAbsoluteFile();
        }

        private static void generateIcoFromPng(File png, File ico) throws Exception {
            // simple ICO writer (PNG embedded)
            BufferedImage src = ImageIO.read(png);
            int[] sizes = new int[]{256,48,32,16};
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            ByteArrayOutputStream dir = new ByteArrayOutputStream();
            int offset = 6 + 16*sizes.length;
            for (int size : sizes) {
                BufferedImage img = new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = img.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(src,0,0,size,size,null); g.dispose();
                ByteArrayOutputStream pngBytes = new ByteArrayOutputStream();
                ImageIO.write(img, "png", pngBytes);
                byte[] data = pngBytes.toByteArray();
                int w = size==256?0:size;
                dir.write(w); dir.write(w); dir.write(0); dir.write(0);
                writeShortLE(dir,1); writeShortLE(dir,32); writeIntLE(dir,data.length); writeIntLE(dir,offset);
                body.write(data); offset += data.length;
            }
            FileOutputStream fos = new FileOutputStream(ico);
            writeShortLE(fos,0); writeShortLE(fos,1); writeShortLE(fos,sizes.length);
            fos.write(dir.toByteArray()); fos.write(body.toByteArray()); fos.close();
        }
        private static void writeShortLE(OutputStream os,int v)throws Exception{ os.write(v & 0xFF); os.write((v>>>8)&0xFF); }
        private static void writeIntLE(OutputStream os,int v)throws Exception{ os.write(v&0xFF); os.write((v>>>8)&0xFF); os.write((v>>>16)&0xFF); os.write((v>>>24)&0xFF); }

        private void updateInfo(){
            StringBuilder sb=new StringBuilder();
            if (sourceFile!=null) sb.append("Источник: ").append(sourceFile.getName());
            if (workingV3!=null) sb.append("   |   LIMG: ").append(String.format("%.1f KB", outBytes/1024.0)).append(", ").append(workingV3.paletteRgb.length/3).append(" цветов, база ").append(workingV3.baseWidth).append("x").append(workingV3.baseHeight);
            if (similarity>0) sb.append(String.format("   |   Схожесть: %.1f%%", similarity));
            if (sourceFile!=null && outBytes>0) sb.append(String.format("   |   Сжатие: x%.1f", (sourceFile.length()/(double)Math.max(1,outBytes))));
            if (sb.length()==0) sb.append("Откройте фото и нажмите \"Конвертировать\".");
            final String t=sb.toString(); SwingUtilities.invokeLater(()->lblInfo.setText(t));
        }

        private static int parseTarget(String s){ try{ return Integer.parseInt(s.replace(" KB","").trim()); }catch(Exception e){ return 60; } }
        private static LimgV3Encoder.Detail detailFromIndex(int i){ switch(i){ case 0: return LimgV3Encoder.Detail.LOW; case 1: return LimgV3Encoder.Detail.MEDIUM; case 3: return LimgV3Encoder.Detail.ULTRA; default: return LimgV3Encoder.Detail.HIGH; } }
        private static LimgV3Encoder.PaletteMode paletteFromIndex(int i){ switch(i){ case 1: return LimgV3Encoder.PaletteMode.MONO; case 2: return LimgV3Encoder.PaletteMode.RGB; case 3: return LimgV3Encoder.PaletteMode.RETRO16; default: return LimgV3Encoder.PaletteMode.AUTO; } }

        private static BufferedImage renderAny(Object img,int w,int h){ if(img instanceof LimgV3Image) return LimgV3Renderer.render((LimgV3Image)img,w,h); if(img instanceof LimgV2Image) return LimgV2Renderer.render((LimgV2Image)img,w,h,((LimgV2Image)img).layers.size()); if(img instanceof LimgImage) return LimgRenderer.render((LimgImage)img,w,h,((LimgImage)img).layers.size()); return new BufferedImage(Math.max(1,w),Math.max(1,h),BufferedImage.TYPE_INT_ARGB); }
        private static int getW(Object img){ if(img instanceof LimgV3Image) return ((LimgV3Image)img).refWidth; if(img instanceof LimgV2Image) return ((LimgV2Image)img).refWidth; if(img instanceof LimgImage) return ((LimgImage)img).refWidth; return 1; }
        private static int getH(Object img){ if(img instanceof LimgV3Image) return ((LimgV3Image)img).refHeight; if(img instanceof LimgV2Image) return ((LimgV2Image)img).refHeight; if(img instanceof LimgImage) return ((LimgImage)img).refHeight; return 1; }
        private static int LimgV3IOBytes(LimgV3Image img){ try{ return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV3IO.serializePayload(img)).length; }catch(Exception e){ return 0; } }
        private static double similarityCalc(BufferedImage src, LimgV3Image img){ BufferedImage r=LimgV3Renderer.render(img, Math.min(src.getWidth(),512), Math.min(src.getHeight(),512)); BufferedImage s=scaleSmall(src,512); int w=Math.min(r.getWidth(),s.getWidth()), h=Math.min(r.getHeight(),s.getHeight()); long sum=0; int cnt=0; for(int y=0;y<h;y+=2) for(int x=0;x<w;x+=2){ int a=r.getRGB(x,y), b=s.getRGB(x,y); int dr=((a>>>16)&255)-((b>>>16)&255); int dg=((a>>>8)&255)-((b>>>8)&255); int db=(a&255)-(b&255); sum+=dr*dr+dg*dg+db*db; cnt+=3;} if(cnt==0) return 100; return Math.max(0,Math.min(100,100-Math.sqrt(sum/(double)cnt)*1.2)); }
        private static BufferedImage scaleSmall(BufferedImage src,int longSide){ int w=src.getWidth(),h=src.getHeight(); double scale=(double)longSide/Math.max(w,h); if(scale>1) scale=1; int tw=Math.max(1,(int)Math.round(w*scale)); int th=Math.max(1,(int)Math.round(h*scale)); BufferedImage out=new BufferedImage(tw,th,BufferedImage.TYPE_INT_ARGB); Graphics2D g=out.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g.drawImage(src,0,0,tw,th,null); g.dispose(); return out; }
        private String suggestName(){ if(sourceFile!=null){ String n=sourceFile.getName(); int dot=n.lastIndexOf('.'); return dot>0?n.substring(0,dot):n; } return "limg_image"; }
        private void showError(String title, Exception ex){ ex.printStackTrace(); JOptionPane.showMessageDialog(frame,title+"\n"+ex.getMessage(),"Ошибка",JOptionPane.ERROR_MESSAGE); }
    }
}
