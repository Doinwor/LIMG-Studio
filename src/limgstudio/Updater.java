package limgstudio;

import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class Updater {
    public static final String APP_VERSION = "3.1.3";
    private static final String VERSION_URL = "https://raw.githubusercontent.com/Doinwor/LIMG-Studio/main/version.json";
    private static final String JAR_URL = "https://github.com/Doinwor/LIMG-Studio/raw/main/LIMGStudio.jar";
    private static final String RELEASES_URL = "https://github.com/Doinwor/LIMG-Studio";

    private Updater() {}

    public static void checkAsync(Component parent, File openedFile) {
        Thread t = new Thread(() -> {
            try {
                Info info = fetchInfo();
                if (info == null || info.version == null) return;
                if (!isNewer(info.version, APP_VERSION)) return;
                SwingUtilities.invokeLater(() -> promptUpdate(parent, info, openedFile));
            } catch (Exception ignored) {}
        }, "limg-update-check");
        t.setDaemon(true);
        t.start();
    }

    public static void checkManual(Component parent, File openedFile) {
        final JDialog wait = new JDialog(SwingUtilities.getWindowAncestor(parent), "Проверка обновлений", Dialog.ModalityType.APPLICATION_MODAL);
        JLabel l = new JLabel("Проверка обновлений на GitHub...");
        l.setBorder(BorderFactory.createEmptyBorder(16,16,16,16));
        wait.add(l);
        wait.pack();
        wait.setLocationRelativeTo(parent);
        Thread t = new Thread(() -> {
            Info info = fetchInfo();
            SwingUtilities.invokeLater(() -> {
                wait.dispose();
                if (info == null || info.version == null) {
                    JOptionPane.showMessageDialog(parent, "Не удалось проверить обновления.\nПроверьте интернет и попробуйте позже.\n\nТекущая версия: " + APP_VERSION, "Обновление LIMG Studio", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                if (!isNewer(info.version, APP_VERSION)) {
                    JOptionPane.showMessageDialog(parent, "У вас установлена актуальная версия LIMG Studio.\n\nТекущая версия: " + APP_VERSION, "Обновление LIMG Studio", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                promptUpdate(parent, info, openedFile);
            });
        }, "limg-update-manual");
        t.setDaemon(true);
        t.start();
        wait.setVisible(true);
    }

    static final class Info {
        String version;
        String notes;
        String jarUrl;
    }

    private static Info fetchInfo() {
        try {
            String json = httpGet(VERSION_URL);
            if (json == null) return null;
            Info i = new Info();
            i.version = jsonStr(json, "version");
            i.notes = jsonStr(json, "notes");
            i.jarUrl = jsonStr(json, "jar");
            if (i.jarUrl == null || i.jarUrl.trim().isEmpty()) i.jarUrl = JAR_URL;
            return i;
        } catch (Exception e) {
            return null;
        }
    }

    private static String httpGet(String url) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setInstanceFollowRedirects(true);
        con.setConnectTimeout(8000);
        con.setReadTimeout(10000);
        con.setRequestProperty("User-Agent", "LIMGStudio/" + APP_VERSION);
        int code = con.getResponseCode();
        if (code < 200 || code >= 300) { con.disconnect(); return null; }
        InputStream is = con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) >= 0) bos.write(buf, 0, n);
        is.close();
        con.disconnect();
        return new String(bos.toByteArray(), Charset.forName("UTF-8"));
    }

    private static void downloadTo(String url, File out, JProgressBar bar, JLabel label) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setInstanceFollowRedirects(true);
        con.setConnectTimeout(15000);
        con.setReadTimeout(30000);
        con.setRequestProperty("User-Agent", "LIMGStudio/" + APP_VERSION);
        int code = con.getResponseCode();
        if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
        long total = con.getContentLengthLong();
        InputStream is = con.getInputStream();
        FileOutputStream fos = new FileOutputStream(out);
        try {
            byte[] buf = new byte[65536];
            long got = 0;
            int n;
            while ((n = is.read(buf)) >= 0) {
                fos.write(buf, 0, n);
                got += n;
                final long g = got, t = total;
                SwingUtilities.invokeLater(() -> {
                    if (t > 0) {
                        bar.setIndeterminate(false);
                        bar.setValue((int) Math.max(0, Math.min(100, g * 100 / t)));
                        label.setText("Скачивание: " + (g / 1024) + " / " + (t / 1024) + " КБ");
                    } else {
                        bar.setIndeterminate(true);
                        label.setText("Скачивание: " + (g / 1024) + " КБ");
                    }
                });
            }
        } finally {
            try { fos.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
            con.disconnect();
        }
    }

    private static void promptUpdate(Component parent, Info info, File openedFile) {
        String notes = info.notes == null ? "" : ("\n\nЧто нового:\n" + info.notes);
        String msg = "Доступна новая версия LIMG Studio: " + info.version + "\n" +
                "У вас установлена версия: " + APP_VERSION + notes +
                "\n\nОбновить сейчас?";
        int ans = JOptionPane.showConfirmDialog(parent, msg, "Обновление LIMG Studio", JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
        if (ans != JOptionPane.YES_OPTION) return;
        doUpdate(parent, info, openedFile);
    }

    private static void doUpdate(Component parent, Info info, File openedFile) {
        final JDialog dlg = new JDialog(SwingUtilities.getWindowAncestor(parent), "Обновление LIMG Studio", Dialog.ModalityType.APPLICATION_MODAL);
        dlg.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dlg.setSize(460, 160);
        dlg.setLocationRelativeTo(parent);
        JPanel p = new JPanel(new BorderLayout(10, 10));
        p.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        final JLabel label = new JLabel("Подготовка...");
        final JProgressBar bar = new JProgressBar(0, 100);
        bar.setStringPainted(true);
        p.add(label, BorderLayout.NORTH);
        p.add(bar, BorderLayout.CENTER);
        dlg.setContentPane(p);

        Thread t = new Thread(() -> {
            try {
                File jar = currentJar();
                if (jar == null || !jar.isFile()) throw new IOException("Не найден текущий LIMGStudio.jar для обновления.");
                File dir = jar.getParentFile();
                File update = new File(dir, "LIMGStudio.jar.update");
                downloadTo(info.jarUrl, update, bar, label);

                SwingUtilities.invokeLater(() -> { label.setText("Установка обновления..."); bar.setIndeterminate(true); });
                // basic sanity check: zip/jar signature
                if (update.length() < 100000) throw new IOException("Скачанный файл слишком маленький, обновление отменено.");

                File script = new File(dir, "apply-update.cmd");
                writeUpdateScript(script, jar, update, openedFile);
                new ProcessBuilder("cmd", "/c", script.getAbsolutePath()).directory(dir).start();

                SwingUtilities.invokeLater(() -> {
                    dlg.dispose();
                    // close app
                    System.exit(0);
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    dlg.dispose();
                    JOptionPane.showMessageDialog(parent,
                            "Не удалось обновить автоматически:\n" + ex.getMessage() +
                            "\n\nМожно скачать новую версию вручную:\n" + RELEASES_URL,
                            "Обновление LIMG Studio", JOptionPane.WARNING_MESSAGE);
                });
            }
        }, "limg-update");
        t.setDaemon(true);
        t.start();
        dlg.setVisible(true);
    }

    private static void writeUpdateScript(File script, File jar, File update, File openedFile) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("setlocal\r\n");
        sb.append("cd /d \"%~dp0\"\r\n");
        sb.append("ping -n 3 127.0.0.1 >nul\r\n");
        sb.append("copy /y \"").append(update.getName()).append("\" \"").append(jar.getName()).append("\" >nul\r\n");
        sb.append("del /q \"").append(update.getName()).append("\" >nul 2>&1\r\n");
        String java = Installer.findJavaw(jar.getParentFile());
        if (java == null) java = "javaw.exe";
        sb.append("start \"\" \"").append(java).append("\" -Dsun.java2d.d3d=false -jar \"").append(jar.getAbsolutePath()).append("\"");
        if (openedFile != null && openedFile.exists()) {
            sb.append(" \"").append(openedFile.getAbsolutePath()).append("\"");
        }
        sb.append("\r\n");
        sb.append("del /q \"%~f0\" >nul 2>&1\r\n");
        FileOutputStream fos = new FileOutputStream(script);
        try { fos.write(sb.toString().getBytes("Windows-1251")); } finally { fos.close(); }
    }

    public static File currentJar() {
        try {
            File jar = new File(Updater.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (jar.isFile() && jar.getName().toLowerCase().endsWith(".jar")) return jar.getAbsoluteFile();
        } catch (Exception ignored) {}
        return null;
    }

    static boolean isNewer(String remote, String local) {
        int[] r = parseVer(remote);
        int[] l = parseVer(local);
        for (int i = 0; i < Math.max(r.length, l.length); i++) {
            int rv = i < r.length ? r[i] : 0;
            int lv = i < l.length ? l[i] : 0;
            if (rv > lv) return true;
            if (rv < lv) return false;
        }
        return false;
    }

    private static int[] parseVer(String v) {
        if (v == null) return new int[]{0};
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        String[] parts = v.split("[^0-9]+");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i]); } catch (Exception e) { out[i] = 0; }
        }
        return out;
    }

    private static String jsonStr(String json, String key) {
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int c = json.indexOf(':', i + needle.length());
        if (c < 0) return null;
        int q = json.indexOf('"', c + 1);
        if (q < 0) return null;
        StringBuilder sb = new StringBuilder();
        boolean esc = false;
        for (int k = q + 1; k < json.length(); k++) {
            char ch = json.charAt(k);
            if (esc) { sb.append(ch); esc = false; continue; }
            if (ch == '\\') { esc = true; continue; }
            if (ch == '"') break;
            sb.append(ch);
        }
        return sb.toString();
    }
}
