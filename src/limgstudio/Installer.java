package limgstudio;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;

/**
 * Установка LIMG Studio на Windows 7 - Windows 11 (32/64 бит).
 * Алгоритмы конвертации не затрагиваются.
 */
public final class Installer {
    public static final String VERSION = "3.4.3";
    public static final String APP_NAME = "LIMG Studio";
    public static final String PROG_ID = "LIMG.Image";

    // Актуальный 32-битный JRE 8: работает и на 32-бит, и на 64-бит Windows 7-11
    private static final String JRE_API = "https://api.adoptium.net/v3/assets/latest/8/hotspot?architecture=x86&image_type=jre&os=windows&vendor=eclipse";
    private static final String JRE_FALLBACK_URL = "https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u472-b08/OpenJDK8U-jre_x86-32_windows_hotspot_8u472b08.zip";
    private static final String JRE_FALLBACK_SHA = "21a2c5af684a658f1484daa85eabf4961ab9de28c0efbf31da2381d77fce3b5f";

    private Installer() {}

    public static void main(String[] args) {
        if (args.length >= 2 && "--uninstall".equals(args[0])) {
            uninstall(new File(args[1]));
            return;
        }
        if (args.length >= 2 && "--install".equals(args[0])) {
            Options o = new Options();
            o.targetDir = (args.length >= 3 ? new File(args[2]) : defaultInstallDir()).getAbsoluteFile();
            StringBuilder log = new StringBuilder();
            try {
                System.out.println("LIMG Studio Setup v" + VERSION);
                performInstall(o, (text, pct) -> System.out.println("[" + pct + "%] " + text), log);
                System.out.println("ГОТОВО: " + o.targetDir.getAbsolutePath());
                System.out.println("Java: " + findJavaw(o.targetDir));
                if (log.length() > 0) System.out.println(log.toString().trim());
            } catch (Exception ex) {
                System.err.println("ОШИБКА УСТАНОВКИ: " + ex);
                if (log.length() > 0) System.err.println(log.toString().trim());
                System.exit(1);
            }
            return;
        }
        openWizard(null);
    }

    public static void openWizard(Frame owner) {
        SwingUtilities.invokeLater(() -> new Wizard(owner).setVisible(true));
    }

    // ------------------------------------------------------------------ общие утилиты

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static File appDir() {
        try {
            File jar = new File(Installer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            File dir = jar.isFile() ? jar.getParentFile() : jar;
            if (dir != null) {
                if ("out".equalsIgnoreCase(dir.getName()) && dir.getParentFile() != null
                        && new File(dir.getParentFile(), "LIMGStudio.jar").exists()) {
                    return dir.getParentFile();
                }
                return dir;
            }
        } catch (Exception ignored) {}
        return new File(".").getAbsoluteFile();
    }

    public static File defaultInstallDir() {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.trim().isEmpty()) {
            local = System.getProperty("user.home") + "\\AppData\\Local";
        }
        return new File(new File(local), "LIMGStudio");
    }

    public static String wscriptExe() {
        String root = System.getenv("SystemRoot");
        if (root == null || root.isEmpty()) root = "C:\\Windows";
        File w = new File(new File(root), "System32\\wscript.exe");
        return w.exists() ? w.getAbsolutePath() : "wscript.exe";
    }

    static int runCmd(String[] cmd, StringBuilder log) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            InputStream is = p.getInputStream();
            while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
            is.close();
            int code = p.waitFor();
            String out = new String(baos.toByteArray(), Charset.forName("cp1251")).trim();
            if (log != null) {
                log.append(code).append(": ").append(join(cmd)).append('\n');
                if (!out.isEmpty()) log.append("   ").append(out.replace("\r\n", "\n").replace("\n", "\n   ")).append('\n');
            }
            return code;
        } catch (Exception ex) {
            if (log != null) log.append("ERR: ").append(join(cmd)).append(" -> ").append(ex).append('\n');
            return -1;
        }
    }

    private static String join(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    static int regAdd(String key, String name, String value, StringBuilder log) {
        List<String> cmd = new ArrayList<String>();
        cmd.add("reg"); cmd.add("add"); cmd.add(key);
        if (name == null || name.isEmpty()) cmd.add("/ve"); else { cmd.add("/v"); cmd.add(name); }
        cmd.add("/t"); cmd.add("REG_SZ");
        if (value != null && !value.isEmpty()) {
            cmd.add("/d");
            // reg.exe требует экранирования кавычек внутри значения
            cmd.add(value.replace("\"", "\\\""));
        }
        cmd.add("/f");
        return runCmd(cmd.toArray(new String[0]), log);
    }

    static int regAddDword(String key, String name, String value, StringBuilder log) {
        return runCmd(new String[]{"reg", "add", key, "/v", name, "/t", "REG_DWORD", "/d", value, "/f"}, log);
    }

    static int regDelete(String key, StringBuilder log) {
        return runCmd(new String[]{"reg", "delete", key, "/f"}, log);
    }

    static String queryRegValue(String key, String name) {
        try {
            Process p = new ProcessBuilder("reg", "query", key, "/v", name).redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "cp1251"));
            String line, val = null;
            while ((line = br.readLine()) != null) {
                int i = line.indexOf("REG_SZ");
                if (i >= 0) val = line.substring(i + 6).trim();
            }
            br.close(); p.waitFor();
            return val;
        } catch (Exception ignored) { return null; }
    }

    static void refreshShellIcons(StringBuilder log) {
        runCmd(new String[]{"ie4uinit.exe", "-ClearIconCache"}, log);   // Win7
        runCmd(new String[]{"ie4uinit.exe", "-show"}, log);             // Win8+
        runCmd(new String[]{"rundll32.exe", "user32.dll,UpdatePerUserSystemParameters"}, log);
    }

    static String regEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** UTF-16LE с BOM — корректно читается reg.exe на Win7-Win11 с любой локалью */
    static void writeRegFile(File reg, String cmdOpen, String iconPath) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("Windows Registry Editor Version 5.00\r\n\r\n");
        sb.append("[-HKEY_CURRENT_USER\\Software\\Classes\\LIMGStudio.limg]\r\n\r\n");
        sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\.limg]\r\n");
        sb.append("@=\"LIMG.Image\"\r\n");
        sb.append("\"PerceivedType\"=\"image\"\r\n\r\n");
        sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\.limg\\OpenWithProgids]\r\n");
        sb.append("\"LIMG.Image\"=\"\"\r\n\r\n");
        sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\LIMG.Image]\r\n");
        sb.append("@=\"LIMG Image\"\r\n\r\n");
        if (iconPath != null && !iconPath.isEmpty()) {
            sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\LIMG.Image\\DefaultIcon]\r\n");
            sb.append("@=\"").append(regEscape(iconPath)).append("\"\r\n\r\n");
        }
        sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\LIMG.Image\\shell\\open]\r\n");
        sb.append("\"FriendlyAppName\"=\"LIMG Studio\"\r\n\r\n");
        sb.append("[HKEY_CURRENT_USER\\Software\\Classes\\LIMG.Image\\shell\\open\\command]\r\n");
        sb.append("@=\"").append(regEscape(cmdOpen)).append("\"\r\n");
        FileOutputStream fos = new FileOutputStream(reg);
        try {
            fos.write(0xFF); fos.write(0xFE);
            fos.write(sb.toString().getBytes("UTF-16LE"));
        } finally { fos.close(); }
    }

    static int registerFormat(File dir, String cmdOpen, String iconPath, StringBuilder log) throws IOException {
        // Удаляем устаревшие/битые регистрации предыдущих версий
        regDelete("HKCU\\Software\\Classes\\LIMGStudio.limg", log);
        regDelete("HKCU\\Software\\Classes\\.limg\\OpenWithProgids\\LIMGStudio.limg", log);

        File reg = new File(dir, "install-limg-format.reg");
        writeRegFile(reg, cmdOpen, iconPath);
        int imp = runCmd(new String[]{"reg", "import", reg.getAbsolutePath()}, log);
        regAdd("HKCU\\Software\\Classes\\.limg", "", PROG_ID, log);
        regAdd("HKCU\\Software\\Classes\\.limg", "PerceivedType", "image", log);
        regAdd("HKCU\\Software\\Classes\\.limg\\OpenWithProgids", PROG_ID, "", log);
        regAdd("HKCU\\Software\\Classes\\" + PROG_ID, "", "LIMG Image", log);
        if (iconPath != null && !iconPath.isEmpty()) {
            regAdd("HKCU\\Software\\Classes\\" + PROG_ID + "\\DefaultIcon", "", iconPath, log);
        }
        regAdd("HKCU\\Software\\Classes\\" + PROG_ID + "\\shell\\open", "FriendlyAppName", APP_NAME, log);
        regAdd("HKCU\\Software\\Classes\\" + PROG_ID + "\\shell\\open\\command", "", cmdOpen, log);
        refreshShellIcons(log);
        return imp;
    }

    /**
     * Проверка, что Java действительно полная и рабочая, а не обрывок распаковки/загрузки.
     * Раньше хватало наличия bin\javaw.exe — из-за этого битый runtime ломал открытие .limg
     * с ошибкой «could not open jvm.cfg».
     */
    public static boolean isValidJava(File javaw) {
        if (javaw == null || !javaw.isFile() || javaw.length() < 100000) return false;
        File bin = javaw.getParentFile();
        File home = bin == null ? null : bin.getParentFile();
        if (home == null) return false;
        File javaExe = new File(bin, "java.exe");
        boolean complete = (new File(home, "lib\\jvm.cfg").isFile()
                || new File(home, "lib\\i386\\jvm.cfg").isFile()
                || new File(home, "lib\\amd64\\jvm.cfg").isFile())
                && new File(home, "bin\\jli.dll").isFile()
                && (new File(home, "bin\\client\\jvm.dll").isFile()
                    || new File(home, "bin\\server\\jvm.dll").isFile())
                && (new File(home, "lib\\rt.jar").isFile() || new File(home, "lib\\modules").isFile());
        if (complete) return javaExe.isFile();
        // Oracle java8path: тонкий переключатель на реальную JRE, своих lib/jvm.cfg не содержит
        if ("java8path".equalsIgnoreCase(bin.getName()) && javaExe.isFile()) {
            try {
                File out = File.createTempFile("limg-java-check-", ".txt");
                try {
                    Process p = new ProcessBuilder(javaExe.getAbsolutePath(), "-version")
                            .redirectErrorStream(true).redirectOutput(out).start();
                    if (!p.waitFor(6, TimeUnit.SECONDS)) { p.destroyForcibly(); return false; }
                    String s = new String(Files.readAllBytes(out.toPath()), Charset.forName("UTF-8"));
                    return p.exitValue() == 0 && (s.contains("version") || s.contains("Version"));
                } finally { out.delete(); }
            } catch (Exception e) { return false; }
        }
        return false;
    }

    /** Поиск рабочей Java: встроенный JRE → java.home → JAVA_HOME → реестр → стандартные папки */
    public static String findJavaw(File... extraRoots) {
        for (File root : extraRoots) {
            if (root == null) continue;
            File w = new File(root, "runtime\\jre8\\bin\\javaw.exe");
            if (isValidJava(w)) return w.getAbsolutePath();
            w = new File(root, "bin\\javaw.exe");
            if (isValidJava(w)) return w.getAbsolutePath();
        }
        String home = System.getProperty("java.home");
        if (home != null) {
            File w = new File(home, "bin\\javaw.exe");
            if (isValidJava(w)) return w.getAbsolutePath();
        }
        String envHome = System.getenv("JAVA_HOME");
        if (envHome != null && !envHome.trim().isEmpty()) {
            File w = new File(envHome.trim(), "bin\\javaw.exe");
            if (isValidJava(w)) return w.getAbsolutePath();
        }
        String[] regRoots = {
            "HKLM\\SOFTWARE\\JavaSoft\\Java Runtime Environment",
            "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Runtime Environment",
            "HKCU\\Software\\JavaSoft\\Java Runtime Environment",
            "HKLM\\SOFTWARE\\JavaSoft\\Java Development Kit",
            "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Development Kit"
        };
        for (String root : regRoots) {
            String jh = queryRegValue(root, "JavaHome");
            if (jh != null) {
                File w = new File(jh, "bin\\javaw.exe");
                if (isValidJava(w)) return w.getAbsolutePath();
            }
            String cur = queryRegValue(root, "CurrentVersion");
            if (cur != null) {
                jh = queryRegValue(root + "\\" + cur, "JavaHome");
                if (jh != null) {
                    File w = new File(jh, "bin\\javaw.exe");
                    if (isValidJava(w)) return w.getAbsolutePath();
                }
            }
        }
        String[] envNames = {"ProgramFiles(x86)", "ProgramFiles"};
        for (String envName : envNames) {
            String base = System.getenv(envName);
            if (base == null || base.isEmpty()) continue;
            File shim = new File(base + "\\Common Files\\Oracle\\Java\\java8path\\javaw.exe");
            if (isValidJava(shim)) return shim.getAbsolutePath();
            File[] parentDirs = {new File(base, "Java"), new File(base, "Eclipse Adoptium"), new File(base, "AdoptOpenJDK")};
            for (File parentDir : parentDirs) {
                File[] subs = parentDir.listFiles();
                if (subs == null) continue;
                Arrays.sort(subs);
                for (int i = subs.length - 1; i >= 0; i--) {
                    File w = new File(subs[i], "bin\\javaw.exe");
                    if (isValidJava(w)) return w.getAbsolutePath();
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ скачивание и распаковка JRE 8

    interface Progress { void update(String text, int percent); }

    static void downloadJre(File destZip, Progress progress) throws Exception {
        ensureTls12();
        String url = JRE_FALLBACK_URL;
        String expectedSha = JRE_FALLBACK_SHA;
        try {
            HttpURLConnection con = (HttpURLConnection) new URL(JRE_API).openConnection();
            con.setRequestProperty("User-Agent", "LIMGStudio/" + VERSION);
            con.setConnectTimeout(15000);
            con.setReadTimeout(15000);
            if (con.getResponseCode() == 200) {
                String json = readAll(con.getInputStream());
                con.disconnect();
                int p = json.indexOf("\"package\"");
                String section = p >= 0 ? json.substring(p) : json;
                String pkgLink = extractJson(section, "\"link\"");
                String pkgSha = extractJson(section, "\"checksum\"");
                if (pkgLink != null && pkgLink.endsWith(".zip") && pkgSha != null && pkgSha.length() == 64) {
                    url = pkgLink; expectedSha = pkgSha;
                }
            } else con.disconnect();
        } catch (Exception ignored) {}

        // Офлайн-вариант: пользователь положил скачанный архив в папку установки
        if (destZip.exists() && expectedSha.equalsIgnoreCase(sha256(destZip))) {
            if (progress != null) progress.update("Найден готовый архив Java 8", 70);
            return;
        }
        if (progress != null) progress.update("Загрузка 32-битного Java 8 (Adoptium Temurin)...", 0);
        File parent = destZip.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        FileOutputStream fos = new FileOutputStream(destZip);
        try {
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            con.setInstanceFollowRedirects(true);
            con.setRequestProperty("User-Agent", "LIMGStudio/" + VERSION);
            con.setConnectTimeout(20000);
            con.setReadTimeout(60000);
            int code = con.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("Сервер вернул HTTP " + code);
            long total = con.getContentLengthLong();
            InputStream is = con.getInputStream();
            byte[] buf = new byte[65536];
            long got = 0;
            int n;
            int lastPct = -1;
            while ((n = is.read(buf)) >= 0) {
                fos.write(buf, 0, n);
                got += n;
                if (progress != null && total > 0) {
                    int pct = (int) (got * 70 / total);
                    if (pct != lastPct) { lastPct = pct; progress.update("Загрузка Java 8: " + (got / 1048576) + " / " + (total / 1048576) + " МБ", pct); }
                }
            }
            is.close(); con.disconnect();
        } finally { fos.close(); }

        String sha = sha256(destZip);
        if (!expectedSha.equalsIgnoreCase(sha)) {
            destZip.delete();
            throw new IOException("Контрольная сумма Java не совпала. Повторите установку или проверьте соединение.");
        }
        if (progress != null) progress.update("Проверка Java 8 завершена", 70);
    }

    private static void ensureTls12() {
        try { HttpsURLConnection.setDefaultSSLSocketFactory(SSLContext.getInstance("TLSv1.2").getSocketFactory()); }
        catch (Exception ignored) {}
    }

    private static String readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) >= 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static String extractJson(String json, String key) {
        int i = json.indexOf(key);
        while (i >= 0) {
            int c = json.indexOf(':', i + key.length());
            if (c < 0) return null;
            int q = json.indexOf('"', c);
            if (q < 0 || q - c > 10) { i = json.indexOf(key, i + key.length()); continue; }
            int e = json.indexOf('"', q + 1);
            if (e < 0) return null;
            return json.substring(q + 1, e);
        }
        return null;
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream is = new FileInputStream(f);
        byte[] buf = new byte[65536]; int n;
        while ((n = is.read(buf)) >= 0) md.update(buf, 0, n);
        is.close();
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 255));
        return sb.toString();
    }

    /** Распаковка zip с удалением одного корневого каталога (как в архивах Adoptium) */
    static void extractJreZip(File zip, File destDir, Progress progress) throws IOException {
        if (destDir.exists()) deleteTree(destDir);
        if (!destDir.mkdirs()) throw new IOException("Не удалось создать папку: " + destDir);
        java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new FileInputStream(zip));
        try {
            java.util.zip.ZipEntry e;
            String rootPrefix = null;
            byte[] buf = new byte[65536];
            int count = 0;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName().replace('/', '\\');
                if (rootPrefix == null) {
                    int slash = name.indexOf('\\');
                    rootPrefix = slash > 0 ? name.substring(0, slash + 1) : "";
                }
                if (!rootPrefix.isEmpty()) {
                    if (!name.startsWith(rootPrefix)) continue;
                    name = name.substring(rootPrefix.length());
                }
                if (name.isEmpty()) { zis.closeEntry(); continue; }
                File out = new File(destDir, name);
                if (e.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    FileOutputStream fos = new FileOutputStream(out);
                    try {
                        int n;
                        while ((n = zis.read(buf)) >= 0) fos.write(buf, 0, n);
                    } finally { fos.close(); }
                    count++;
                    if (progress != null && count % 40 == 0) {
                        progress.update("Распаковка Java 8: " + count + " файлов...", 70 + Math.min(20, count / 12));
                    }
                }
                zis.closeEntry();
            }
        } finally { zis.close(); }
        File javaw = new File(destDir, "bin\\javaw.exe");
        if (!isValidJava(javaw)) throw new IOException("В архиве нет полной рабочей Java (bin\\javaw.exe, lib\\jvm.cfg)");
    }

    static void copyTree(File src, File dst, Progress progress) throws IOException {
        Files.walkFileTree(src.toPath(), new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(dst.toPath().resolve(src.toPath().relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path target = dst.toPath().resolve(src.toPath().relativize(file));
                copyFile(file.toFile(), target.toFile());
                if (progress != null) progress.update("Копирование: " + file.getFileName(), 90);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void deleteTree(File dir) throws IOException {
        if (!dir.exists()) return;
        Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir); return FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------------------------ ярлыки и лаунчеры

    private static void runVbs(String script, StringBuilder log) {
        File f = writeTempVbs(script);
        try {
            runCmd(new String[]{wscriptExe(), "//nologo", f.getAbsolutePath()}, log);
        } finally { f.delete(); }
    }

    private static File writeTempVbs(String script) {
        try {
            File f = File.createTempFile("limg-setup-", ".vbs");
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(0xFF); fos.write(0xFE);
            fos.write(script.replace("\n", "\r\n").getBytes("UTF-16LE"));
            fos.close();
            return f;
        } catch (IOException e) { throw new RuntimeException(e); }
    }

    static void createShortcut(File lnk, File target, String args, File icon, String description, StringBuilder log) {
        File parent = lnk.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        String iconLine = "";
        if (icon != null && icon.exists()) iconLine = "sc.IconLocation = \"" + vbsStr(icon.getAbsolutePath()) + ",0\"\n";
        String vbs = "Set sh = CreateObject(\"WScript.Shell\")\n" +
                "Set sc = sh.CreateShortcut(\"" + vbsStr(lnk.getAbsolutePath()) + "\")\n" +
                "sc.TargetPath = \"" + vbsStr(target.getAbsolutePath()) + "\"\n" +
                "sc.Arguments = \"" + vbsStr(args) + "\"\n" +
                "sc.WorkingDirectory = \"" + vbsStr(target.getParentFile().getAbsolutePath()) + "\"\n" +
                "sc.Description = \"" + vbsStr(description) + "\"\n" +
                iconLine +
                "sc.Save\n";
        runVbs(vbs, log);
    }

    private static String vbsStr(String s) {
        return s.replace("\"", "\"\"");
    }

    /** Скрытый лаунчер: сначала ПРОВЕРЕННЫЙ встроенный JRE, потом динамический поиск рабочей Java */
    static String launcherVbs() {
        return "Option Explicit\n" +
                "Dim fso, sh, here, jar, javaw, sysJava, args, i, a, cmd, p, jh, cur, ensure, ver\n" +
                "Set fso = CreateObject(\"Scripting.FileSystemObject\")\n" +
                "Set sh = CreateObject(\"WScript.Shell\")\n" +
                "here = fso.GetParentFolderName(WScript.ScriptFullName)\n" +
                "jar = fso.BuildPath(here, \"LIMGStudio.jar\")\n" +
                "If Not fso.FileExists(jar) Then\n" +
                "  MsgBox \"Не найден LIMGStudio.jar в папке: \" & here, 16, \"LIMG Studio\"\n" +
                "  WScript.Quit 1\n" +
                "End If\n" +
                "javaw = \"\"\n" +
                "p = fso.BuildPath(fso.BuildPath(here, \"runtime\"), \"jre8\\bin\\javaw.exe\")\n" +
                "If IsValidJava(p) Then javaw = p\n" +
                "If javaw = \"\" Then sysJava = findJava() Else sysJava = \"\"\n" +
                "ensure = fso.BuildPath(fso.BuildPath(here, \"tools\"), \"ensure-java.vbs\")\n" +
                "' На Windows 7 или без системной Java восстанавливаем рекомендованный 32-битный Temurin JRE 8\n" +
                "If javaw = \"\" And fso.FileExists(ensure) Then\n" +
                "  On Error Resume Next\n" +
                "  ver = sh.RegRead(\"HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\CurrentVersion\")\n" +
                "  On Error GoTo 0\n" +
                "  If ver = \"6.1\" Or sysJava = \"\" Then\n" +
                "    sh.Run \"cscript //nologo \"\"\" & ensure & \"\"\"\", 1, True\n" +
                "    p = fso.BuildPath(fso.BuildPath(here, \"runtime\"), \"jre8\\bin\\javaw.exe\")\n" +
                "    If IsValidJava(p) Then javaw = p\n" +
                "  End If\n" +
                "End If\n" +
                "If javaw = \"\" Then javaw = sysJava\n" +
                "If javaw = \"\" Then\n" +
                "  MsgBox \"Java не найдена или повреждена. Запустите install.cmd для восстановления Java 8.\", 16, \"LIMG Studio\"\n" +
                "  WScript.Quit 1\n" +
                "End If\n" +
                "args = \"\"\n" +
                "For i = 0 To WScript.Arguments.Count - 1\n" +
                "  a = WScript.Arguments(i)\n" +
                "  args = args & \" \"\"\" & Replace(a, \"\"\"\", \"\"\"\"\"\") & \"\"\"\"\n" +
                "Next\n" +
                "cmd = \"\"\"\" & javaw & \"\"\" -Dsun.java2d.d3d=false -jar \"\"\" & jar & \"\"\"\" & args\n" +
                "sh.Run cmd, 0, False\n" +
                "\n" +
                "Function IsValidJava(p)\n" +
                "  IsValidJava = False\n" +
                "  If Not fso.FileExists(p) Then Exit Function\n" +
                "  If fso.GetFile(p).Size < 100000 Then Exit Function\n" +
                "  Dim bin, home, je, tmp, rc, probe\n" +
                "  bin = fso.GetParentFolderName(p)\n" +
                "  home = fso.GetParentFolderName(bin)\n" +
                "  je = fso.BuildPath(bin, \"java.exe\")\n" +
                "  If (fso.FileExists(fso.BuildPath(home, \"lib\\jvm.cfg\")) Or fso.FileExists(fso.BuildPath(home, \"lib\\i386\\jvm.cfg\")) Or fso.FileExists(fso.BuildPath(home, \"lib\\amd64\\jvm.cfg\"))) And _\n" +
                "     fso.FileExists(fso.BuildPath(home, \"bin\\jli.dll\")) And _\n" +
                "     fso.FileExists(fso.BuildPath(home, \"lib\\rt.jar\")) And _\n" +
                "     (fso.FileExists(fso.BuildPath(home, \"bin\\client\\jvm.dll\")) Or fso.FileExists(fso.BuildPath(home, \"bin\\server\\jvm.dll\"))) Then\n" +
                "    If fso.FileExists(je) Then IsValidJava = True\n" +
                "    Exit Function\n" +
                "  End If\n" +
                "  If LCase(fso.GetFileName(bin)) = \"java8path\" And fso.FileExists(je) Then\n" +
                "    tmp = fso.BuildPath(fso.GetSpecialFolder(2), \"limg-java-probe.txt\")\n" +
                "    rc = sh.Run(\"\"\"\" & je & \"\"\" -version > \"\"\" & tmp & \"\"\" 2>&1\", 0, True)\n" +
                "    On Error Resume Next\n" +
                "    probe = fso.OpenTextFile(tmp, 1).ReadAll\n" +
                "    fso.DeleteFile tmp, True\n" +
                "    On Error GoTo 0\n" +
                "    If rc = 0 And InStr(LCase(probe), \"version\") > 0 Then IsValidJava = True\n" +
                "  End If\n" +
                "End Function\n" +
                "\n" +
                "Function findJava()\n" +
                "  Dim h, base, subs, subf, q, roots, r, paths, pp, tmp\n" +
                "  h = sh.ExpandEnvironmentStrings(\"%JAVA_HOME%\")\n" +
                "  If h <> \"%JAVA_HOME%\" And h <> \"\" Then\n" +
                "    tmp = fso.BuildPath(fso.BuildPath(h, \"bin\"), \"javaw.exe\")\n" +
                "    If IsValidJava(tmp) Then findJava = tmp : Exit Function\n" +
                "  End If\n" +
                "  roots = Array(\"HKLM\\SOFTWARE\\JavaSoft\\Java Runtime Environment\", _\n" +
                "    \"HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Runtime Environment\", _\n" +
                "    \"HKCU\\Software\\JavaSoft\\Java Runtime Environment\", _\n" +
                "    \"HKLM\\SOFTWARE\\JavaSoft\\Java Development Kit\", _\n" +
                "    \"HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Development Kit\")\n" +
                "  For Each r In roots\n" +
                "    On Error Resume Next\n" +
                "    cur = sh.RegRead(r & \"\\CurrentVersion\")\n" +
                "    If Err.Number = 0 And cur <> \"\" Then\n" +
                "      jh = sh.RegRead(r & \"\\\" & cur & \"\\JavaHome\")\n" +
                "      If Err.Number = 0 And jh <> \"\" Then\n" +
                "        tmp = fso.BuildPath(fso.BuildPath(jh, \"bin\"), \"javaw.exe\")\n" +
                "        If IsValidJava(tmp) Then findJava = tmp : Exit Function\n" +
                "      End If\n" +
                "    End If\n" +
                "    jh = sh.RegRead(r & \"\\JavaHome\")\n" +
                "    If Err.Number = 0 And jh <> \"\" Then\n" +
                "      tmp = fso.BuildPath(fso.BuildPath(jh, \"bin\"), \"javaw.exe\")\n" +
                "      If IsValidJava(tmp) Then findJava = tmp : Exit Function\n" +
                "    End If\n" +
                "    On Error GoTo 0\n" +
                "  Next\n" +
                "  paths = Array(\"%ProgramFiles(x86)%\", \"%ProgramFiles%\")\n" +
                "  For Each pp In paths\n" +
                "    base = sh.ExpandEnvironmentStrings(pp)\n" +
                "    If base <> pp And base <> \"\" Then\n" +
                "      tmp = fso.BuildPath(base, \"Common Files\\Oracle\\Java\\java8path\\javaw.exe\")\n" +
                "      If IsValidJava(tmp) Then findJava = tmp : Exit Function\n" +
                "      subs = Array(\"Java\", \"Eclipse Adoptium\", \"AdoptOpenJDK\")\n" +
                "      For Each q In subs\n" +
                "        If fso.FolderExists(fso.BuildPath(base, q)) Then\n" +
                "          For Each subf In fso.GetFolder(fso.BuildPath(base, q)).SubFolders\n" +
                "            tmp = fso.BuildPath(fso.BuildPath(subf.Path, \"bin\"), \"javaw.exe\")\n" +
                "            If IsValidJava(tmp) Then findJava = tmp : Exit Function\n" +
                "          Next\n" +
                "        End If\n" +
                "      Next\n" +
                "    End If\n" +
                "  Next\n" +
                "  findJava = \"\"\n" +
                "End Function\n";
    }

    static String uninstallVbs() {
        return "Option Explicit\n" +
                "Dim fso, sh, dir, lnk, desktop, startMenu, cmd, t, args\n" +
                "Set fso = CreateObject(\"Scripting.FileSystemObject\")\n" +
                "Set sh = CreateObject(\"WScript.Shell\")\n" +
                "If WScript.Arguments.Count > 0 Then\n" +
                "  dir = WScript.Arguments(0)\n" +
                "Else\n" +
                "  dir = fso.GetParentFolderName(WScript.ScriptFullName)\n" +
                "  If fso.FolderExists(fso.BuildPath(dir, \"tools\")) Then dir = fso.GetParentFolderName(dir)\n" +
                "End If\n" +
                "If Right(dir, 1) = \"\\\" Then dir = Left(dir, Len(dir) - 1)\n" +
                "Dim tf\n" +
                "On Error Resume Next\n" +
                "sh.RegDelete \"HKCU\\Software\\Classes\\.limg\\OpenWithProgids\\LIMG.Image\"\n" +
                "sh.RegDelete \"HKCU\\Software\\Classes\\.limg\\OpenWithProgids\\LIMGStudio.limg\"\n" +
                "sh.RegDelete \"HKCU\\Software\\Classes\\.limg\\\"\n" +
                "sh.RegDelete \"HKCU\\Software\\Classes\\LIMG.Image\\\"\n" +
                "sh.RegDelete \"HKCU\\Software\\Classes\\LIMGStudio.limg\\\"\n" +
                "sh.RegDelete \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\LIMGStudio\\\"\n" +
                "startMenu = sh.SpecialFolders(\"Programs\") & \"\\LIMG Studio\"\n" +
                "If fso.FolderExists(startMenu) Then fso.DeleteFolder startMenu, True\n" +
                "desktop = sh.SpecialFolders(\"Desktop\") & \"\\LIMG Studio.lnk\"\n" +
                "If fso.FileExists(desktop) Then fso.DeleteFile desktop, True\n" +
                "On Error GoTo 0\n" +
                "sh.Run \"ie4uinit.exe -ClearIconCache\", 0, True\n" +
                "sh.Run \"ie4uinit.exe -show\", 0, True\n" +
                "' Удаление папки отложено: после выхода этого скрипта файлы не заняты\n" +
                "t = sh.ExpandEnvironmentStrings(\"%TEMP%\") & \"\\limg-uninstall.cmd\"\n" +
                "Set tf = fso.CreateTextFile(t, True)\n" +
                "tf.WriteLine \"@echo off\"\n" +
                "tf.WriteLine \"ping -n 2 127.0.0.1 >nul\"\n" +
                "tf.WriteLine \"rmdir /s /q \"\"\" & dir & \"\"\"\"\n" +
                "tf.WriteLine \"del /q \"\"%~f0\"\" >nul 2>&1\"\n" +
                "tf.Close\n" +
                "sh.Run \"cmd /c \"\"\" & t & \"\"\"\", 0, False\n" +
                "MsgBox \"LIMG Studio удалена с компьютера.\", 64, \"LIMG Studio\"\n";
    }

    static void writeText(File f, String text) throws IOException {
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(0xFF); fos.write(0xFE);
            fos.write(text.replace("\n", "\r\n").getBytes("UTF-16LE"));
        } finally { fos.close(); }
    }

    static void ensureIcon(File dir) {
        File ico = new File(dir, "assets\\limg-icon.ico");
        File png = new File(dir, "assets\\limg-icon.png");
        if (ico.exists() || !png.exists()) return;
        try {
            BufferedImage src = ImageIO.read(png);
            int[] sizes = {256, 48, 32, 16};
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            ByteArrayOutputStream dirs = new ByteArrayOutputStream();
            int offset = 6 + 16 * sizes.length;
            for (int size : sizes) {
                BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = img.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(src, 0, 0, size, size, null);
                g.dispose();
                ByteArrayOutputStream pb = new ByteArrayOutputStream();
                ImageIO.write(img, "png", pb);
                byte[] data = pb.toByteArray();
                int wh = size == 256 ? 0 : size;
                dirs.write(wh); dirs.write(wh); dirs.write(0); dirs.write(0);
                writeShortLE(dirs, 1); writeShortLE(dirs, 32); writeIntLE(dirs, data.length); writeIntLE(dirs, offset);
                body.write(data); offset += data.length;
            }
            FileOutputStream fos = new FileOutputStream(ico);
            try {
                writeShortLE(fos, 0); writeShortLE(fos, 1); writeShortLE(fos, sizes.length);
                fos.write(dirs.toByteArray()); fos.write(body.toByteArray());
            } finally { fos.close(); }
        } catch (Exception ignored) {}
    }

    private static void writeShortLE(OutputStream os, int v) throws IOException { os.write(v & 255); os.write((v >>> 8) & 255); }
    private static void writeIntLE(OutputStream os, int v) throws IOException {
        os.write(v & 255); os.write((v >>> 8) & 255); os.write((v >>> 16) & 255); os.write((v >>> 24) & 255);
    }

    // ------------------------------------------------------------------ сама установка

    static final class Options {
        File targetDir = defaultInstallDir();
        boolean bundleJre = true;
        boolean startMenu = true;
        boolean desktopShortcut = false;
        boolean associate = true;
        boolean uninstallEntry = true;
        boolean portableOnly = false;
    }

    static void performInstall(Options o, Progress progress, StringBuilder log) throws Exception {
        File src = appDir();
        File jar = new File(src, "LIMGStudio.jar");
        if (!jar.exists()) throw new IOException("Не найден LIMGStudio.jar в папке: " + src);
        ensureIcon(src);

        File dir = o.targetDir.getAbsoluteFile();
        if (dir.exists() && !dir.isDirectory()) throw new IOException("По указанному пути существует файл: " + dir);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Не удалось создать папку: " + dir);
        File probe = new File(dir, ".write-test");
        FileOutputStream pf = new FileOutputStream(probe); pf.write(1); pf.close(); probe.delete();

        if (progress != null) progress.update("Подготовка папки установки...", 5);

        // Копирование программы
        copyFile(jar, new File(dir, "LIMGStudio.jar"));
        File assets = new File(dir, "assets");
        assets.mkdirs();
        File icoSrc = new File(src, "assets\\limg-icon.ico");
        File pngSrc = new File(src, "assets\\limg-icon.png");
        if (icoSrc.exists()) copyFile(icoSrc, new File(assets, "limg-icon.ico"));
        if (pngSrc.exists()) copyFile(pngSrc, new File(assets, "limg-icon.png"));
        ensureIcon(dir);

        File tools = new File(dir, "tools");
        tools.mkdirs();
        writeText(new File(dir, "LIMGStudio.vbs"), launcherVbs());
        writeText(new File(tools, "uninstall.vbs"), uninstallVbs());
        File srcRun = new File(src, "run.cmd");
        if (srcRun.exists()) copyFile(srcRun, new File(dir, "run.cmd"));
        File srcTools = new File(src, "tools");
        if (srcTools.isDirectory()) {
            File dstTools = new File(dir, "tools");
            dstTools.mkdirs();
            copyTree(srcTools, dstTools, progress);
        }
        // uninstall.cmd в папке установки
        writeAscii(new File(dir, "uninstall.cmd"),
                "@echo off\r\n" +
                "cscript //nologo \"%~dp0tools\\uninstall.vbs\" \"%~dp0.\"\r\n");

        // Встроенный 32-битный JRE 8 (при переустановке сохраняем только ПОЛНЫЙ рабочий runtime;
        // повреждённый/недокачанный удаляем и восстанавливаем)
        if (o.bundleJre) {
            File bundled = new File(dir, "runtime\\jre8");
            File portableJre = new File(src, "runtime\\jre8");
            boolean haveBundled = isValidJava(new File(bundled, "bin\\javaw.exe"));
            if (haveBundled) {
                if (progress != null) progress.update("Используется уже установленный Java 8...", 25);
            } else {
                if (bundled.exists()) {
                    if (progress != null) progress.update("Обнаружен повреждённый Java 8 — восстанавливаем...", 18);
                    deleteTree(bundled);
                }
                if (isValidJava(new File(portableJre, "bin\\javaw.exe"))) {
                    if (progress != null) progress.update("Копирование встроенного Java 8...", 20);
                    copyTree(portableJre, bundled, progress);
                } else {
                    File zip = new File(dir, "jre8-download.zip");
                    downloadJre(zip, progress);
                    if (progress != null) progress.update("Распаковка Java 8...", 72);
                    extractJreZip(zip, bundled, progress);
                    zip.delete();
                }
            }
        }

        if (progress != null) progress.update("Настройка запуска и формата .limg...", 92);

        String javaw = findJavaw(dir);
        if (javaw == null) throw new IOException("Java не найдена. Включите установку встроенного Java 8.");
        String launcher = wscriptExe() + " \"" + new File(dir, "LIMGStudio.vbs").getAbsolutePath() + "\" \"%1\"";
        String icon = new File(assets, "limg-icon.ico").exists()
                ? new File(assets, "limg-icon.ico").getAbsolutePath() : "";

        if (o.associate) {
            registerFormat(dir, launcher, icon, log);
        }

        String[] folders = specialFolders();
        if (o.startMenu) {
            createShortcut(new File(new File(folders[1], "LIMG Studio"), "LIMG Studio.lnk"),
                    new File(wscriptExe()), "\"" + new File(dir, "LIMGStudio.vbs").getAbsolutePath() + "\"",
                    new File(assets, "limg-icon.ico"), APP_NAME + " — конвертация и просмотр .limg", log);
        }
        if (o.desktopShortcut) {
            createShortcut(new File(folders[0], "LIMG Studio.lnk"),
                    new File(wscriptExe()), "\"" + new File(dir, "LIMGStudio.vbs").getAbsolutePath() + "\"",
                    new File(assets, "limg-icon.ico"), APP_NAME, log);
        }
        if (o.uninstallEntry && !o.portableOnly) {
            String unKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\LIMGStudio";
            regAdd(unKey, "DisplayName", APP_NAME, log);
            regAdd(unKey, "DisplayVersion", VERSION, log);
            regAdd(unKey, "Publisher", "LIMG Studio", log);
            regAdd(unKey, "InstallLocation", dir.getAbsolutePath(), log);
            regAdd(unKey, "UninstallString", "\"" + wscriptExe() + "\" \"" + new File(tools, "uninstall.vbs").getAbsolutePath() + "\" \"" + dir.getAbsolutePath() + "\"", log);
            if (!icon.isEmpty()) regAdd(unKey, "DisplayIcon", icon, log);
            regAddDword(unKey, "EstimatedSize", String.valueOf(dirSizeKB(dir)), log);
            regAdd(unKey, "NoModify", "1", log);
            regAdd(unKey, "NoRepair", "1", log);
        }
        writeText(new File(dir, "installed.info"),
                "app=" + APP_NAME + "\nversion=" + VERSION + "\npath=" + dir.getAbsolutePath()
                        + "\njava=" + javaw + "\nbundleJre=" + o.bundleJre + "\n");
        if (progress != null) progress.update("Готово", 100);
    }

    /** Реальные системные папки через WScript.Shell.SpecialFolders (учитывает локализацию Windows) */
    private static String[] specialFolders() {
        String home = System.getProperty("user.home");
        String appData = System.getenv("APPDATA");
        if (appData == null || appData.isEmpty()) appData = home + "\\AppData\\Roaming";
        String defDesktop = new File(home, "Desktop").getAbsolutePath();
        String defPrograms = new File(new File(appData), "Microsoft\\Windows\\Start Menu\\Programs").getAbsolutePath();
        try {
            File out = File.createTempFile("limg-folders-", ".txt");
            File vbs = writeTempVbs(
                    "Set sh = CreateObject(\"WScript.Shell\")\n" +
                    "Set st = CreateObject(\"ADODB.Stream\")\n" +
                    "st.Type = 2 : st.Charset = \"utf-8\" : st.Open\n" +
                    "st.WriteText sh.SpecialFolders(\"Desktop\") & vbLf & sh.SpecialFolders(\"Programs\")\n" +
                    "st.SaveToFile \"" + vbsStr(out.getAbsolutePath()) + "\", 2\n" +
                    "st.Close\n");
            try { runCmd(new String[]{wscriptExe(), "//nologo", vbs.getAbsolutePath()}, null); }
            finally { vbs.delete(); }
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(out), "UTF-8"));
            String d = br.readLine(), p = br.readLine();
            br.close(); out.delete();
            return new String[]{
                (d != null && !d.isEmpty()) ? d : defDesktop,
                (p != null && !p.isEmpty()) ? p : defPrograms
            };
        } catch (Exception ignored) {
            return new String[]{defDesktop, defPrograms};
        }
    }

    private static void writeAscii(File f, String text) throws IOException {
        FileOutputStream fos = new FileOutputStream(f);
        try { fos.write(text.getBytes("US-ASCII")); } finally { fos.close(); }
    }

    private static long dirSizeKB(File dir) {
        final long[] total = {0};
        try {
            Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    total[0] += a.size();
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path f, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception ignored) {}
        return Math.max(1, total[0] / 1024);
    }

    private static void copyFile(File src, File dst) throws IOException {
        copyFile(src.toPath(), dst.toPath());
    }

    /** Безопасная замена: сначала копируем во временный файл, потом заменяем целевой. */
    private static void copyFile(Path src, Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = target.resolveSibling(target.getFileName() + ".limg-new");
        try {
            Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
            if (Files.exists(target)) {
                try {
                    Files.delete(target);
                } catch (IOException busy) {
                    // Может быть занят запущенной копией LIMG Studio
                    throw new IOException("Не удалось заменить файл (закройте LIMG Studio и повторите установку): "
                            + target.toAbsolutePath(), busy);
                }
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moved) {
                Files.copy(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(tmp);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public static void uninstall(File dir) {
        try {
            dir = dir.getAbsoluteFile();
            String vbs = uninstallVbs();
            File f = writeTempVbs(vbs);
            try {
                runCmd(new String[]{wscriptExe(), "//nologo", f.getAbsolutePath(), dir.getAbsolutePath()}, null);
            } finally { f.delete(); }
        } catch (Exception ex) { ex.printStackTrace(); }
    }

    // ------------------------------------------------------------------ мастер установки (Swing)

    private static final class Wizard extends JDialog {
        final CardLayout cards = new CardLayout();
        final JPanel pages = new JPanel(cards);
        final JButton btnBack = new JButton("Назад");
        final JButton btnNext = new JButton("Далее");
        final JButton btnCancel = new JButton("Закрыть");
        final JTextField txtPath = new JTextField();
        final JCheckBox cbBundle = new JCheckBox("Включить 32-битный Java 8 (~37 МБ, рекомендуется)", true);
        final JCheckBox cbStart = new JCheckBox("Ярлык в меню «Пуск»", true);
        final JCheckBox cbDesktop = new JCheckBox("Ярлык на рабочем столе", false);
        final JCheckBox cbAssoc = new JCheckBox("Связать формат .limg (иконка и открытие)", true);
        final JCheckBox cbUninstall = new JCheckBox("Добавить в «Программы и компоненты» (Удалить)", true);
        final JProgressBar progress = new JProgressBar(0, 100);
        final JTextArea logArea = new JTextArea();
        final JLabel stepTitle = new JLabel();
        final StringBuilder log = new StringBuilder();
        final AtomicBoolean busy = new AtomicBoolean(false);
        boolean done = false;
        String current = "welcome";
        boolean failed = false;

        Wizard(Frame owner) {
            super(owner, "Установка LIMG Studio", true);
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
            setSize(680, 520);
            setMinimumSize(new Dimension(600, 460));
            setLocationRelativeTo(owner);
            pages.add(pageWelcome(), "welcome");
            pages.add(pageOptions(), "options");
            pages.add(pageProgress(), "progress");
            pages.add(pageDone(), "done");

            JPanel north = new JPanel(new BorderLayout());
            north.setBackground(new Color(43, 87, 154));
            north.setBorder(new EmptyBorder(14, 20, 14, 20));
            stepTitle.setForeground(Color.WHITE);
            stepTitle.setFont(new Font("Segoe UI", Font.BOLD, 18));
            north.add(stepTitle, BorderLayout.CENTER);
            add(north, BorderLayout.NORTH);
            add(pages, BorderLayout.CENTER);

            JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 10));
            south.setBorder(new MatteBorder(1, 0, 0, 0, new Color(200, 208, 220)));
            south.add(btnBack); south.add(btnNext); south.add(btnCancel);
            add(south, BorderLayout.SOUTH);

            btnBack.addActionListener(e -> goWelcome());
            btnNext.addActionListener(e -> onNext());
            btnCancel.addActionListener(e -> dispose());
            showPage("welcome");
        }

        private void showPage(String name) {
            current = name;
            cards.show(pages, name);
            if ("welcome".equals(name)) { stepTitle.setText("Добро пожаловать в LIMG Studio"); btnBack.setEnabled(false); btnNext.setText("Установить на компьютер"); btnCancel.setText("Отмена"); }
            else if ("options".equals(name)) { stepTitle.setText("Параметры установки"); btnBack.setEnabled(true); btnNext.setText("Установить"); btnCancel.setText("Отмена"); }
            else if ("progress".equals(name)) { stepTitle.setText("Установка..."); btnBack.setEnabled(false); btnNext.setEnabled(false); btnCancel.setText("Отмена"); }
            else if ("done".equals(name)) { stepTitle.setText("Установка завершена"); btnBack.setEnabled(false); btnNext.setText("Запустить LIMG Studio"); btnCancel.setText("Готово"); }
        }

        private void goWelcome() { showPage("welcome"); }

        private JPanel pageWelcome() {
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(244, 247, 251));
            p.setBorder(new EmptyBorder(24, 28, 24, 28));
            String text = "<html><div style='font-family:Segoe UI;font-size:13px;color:#2c3e50'>" +
                    "<b>Мастер установки LIMG Studio</b><br><br>" +
                    "Программа будет установлена в выбранную вами папку (по умолчанию — вAppData\\Local\\LIMGStudio), " +
                    "без прав администратора, на Windows 7 — Windows 11 (32/64 бит).<br><br>" +
                    "Мастер сам:<br>" +
                    "• скопирует студию и иконки;<br>" +
                    "• скачает и установит 32-битный Java 8, если её нет (работает на любой Windows);<br>" +
                    "• зарегистрирует формат .limg, иконку и открытие двойным кликом;<br>" +
                    "• создаст ярлык в «Пуск» и пункт для удаления.<br><br>" +
                    "После установки исходную скачанную папку можно удалить.<br><br>" +
                    "<i>Если Java не нужна или вы хотите просто пользоваться папкой без установки — " +
                    "закройте мастер и запускайте run.cmd напрямую.</i>" +
                    "</div></html>";
            p.add(new JLabel(text), BorderLayout.CENTER);
            return p;
        }

        private JPanel pageOptions() {
            JPanel p = new JPanel();
            p.setBackground(new Color(244, 247, 251));
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            p.setBorder(new EmptyBorder(20, 26, 16, 26));

            JLabel l = new JLabel("Папка установки:");
            l.setAlignmentX(0);
            l.setFont(new Font("Segoe UI", Font.BOLD, 13));
            p.add(l); p.add(Box.createVerticalStrut(6));

            txtPath.setText(defaultInstallDir().getAbsolutePath());
            txtPath.setMaximumSize(new Dimension(1000, 30));
            JPanel pathRow = new JPanel(new BorderLayout(8, 0));
            pathRow.setOpaque(false);
            pathRow.setAlignmentX(0);
            pathRow.add(txtPath, BorderLayout.CENTER);
            JButton browse = new JButton("Обзор...");
            browse.addActionListener(e -> chooseDir());
            pathRow.add(browse, BorderLayout.EAST);
            p.add(pathRow); p.add(Box.createVerticalStrut(14));

            JLabel opts = new JLabel("Что установить:");
            opts.setAlignmentX(0); opts.setFont(new Font("Segoe UI", Font.BOLD, 13));
            p.add(opts); p.add(Box.createVerticalStrut(8));
            JCheckBox[] boxes = {cbBundle, cbStart, cbDesktop, cbAssoc, cbUninstall};
            for (JCheckBox cb : boxes) {
                cb.setAlignmentX(0);
                cb.setOpaque(false);
                cb.setFont(new Font("Segoe UI", Font.PLAIN, 13));
                p.add(cb); p.add(Box.createVerticalStrut(5));
            }
            p.add(Box.createVerticalGlue());
            JLabel hint = new JLabel("<html><div style='color:#556170;font-size:12px'>" +
                    "Java 8 скачивается с официального Adoptium (Temurin) и проверяется по SHA-256. " +
                    "Если интернета нет — положите архив jre8-download.zip в папку установки перед повторной попыткой." +
                    "</div></html>");
            hint.setAlignmentX(0);
            p.add(hint);
            return p;
        }

        private void chooseDir() {
            JFileChooser fc = new JFileChooser(new File(txtPath.getText().trim()));
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("Выберите папку установки");
            if (fc.showDialog(this, "Выбрать") == JFileChooser.APPROVE_OPTION) {
                txtPath.setText(new File(fc.getSelectedFile(), "LIMGStudio").getAbsolutePath());
            }
        }

        private JPanel pageProgress() {
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(244, 247, 251));
            p.setBorder(new EmptyBorder(24, 26, 24, 26));
            progress.setStringPainted(true);
            logArea.setEditable(false);
            logArea.setFont(new Font("Consolas", Font.PLAIN, 11));
            JScrollPane sp = new JScrollPane(logArea);
            p.add(progress, BorderLayout.NORTH);
            p.add(sp, BorderLayout.CENTER);
            return p;
        }

        private JPanel pageDone() {
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(new Color(244, 247, 251));
            p.setBorder(new EmptyBorder(24, 26, 24, 26));
            final JLabel msg = new JLabel();
            p.putClientProperty("doneLabel", msg);
            p.add(msg, BorderLayout.CENTER);
            return p;
        }

        private void onNext() {
            if (failed) { startInstall(); return; }
            if ("welcome".equals(current)) showPage("options");
            else if ("options".equals(current)) startInstall();
            else if ("done".equals(current)) {
                File dir = new File(txtPath.getText().trim());
                runCmd(new String[]{wscriptExe(), "//nologo", new File(dir, "LIMGStudio.vbs").getAbsolutePath()}, null);
                dispose();
            }
        }

        private void startInstall() {
            if (!isWindows()) {
                JOptionPane.showMessageDialog(this, "Установка доступна только в Windows.", "LIMG Studio", JOptionPane.WARNING_MESSAGE);
                return;
            }
            String path = txtPath.getText().trim();
            if (path.isEmpty()) { JOptionPane.showMessageDialog(this, "Укажите папку установки.", "LIMG Studio", JOptionPane.WARNING_MESSAGE); return; }
            final Options o = new Options();
            o.targetDir = new File(path).getAbsoluteFile();
            o.bundleJre = cbBundle.isSelected();
            o.startMenu = cbStart.isSelected();
            o.desktopShortcut = cbDesktop.isSelected();
            o.associate = cbAssoc.isSelected();
            o.uninstallEntry = cbUninstall.isSelected();
            if (o.targetDir.equals(appDir())) {
                JOptionPane.showMessageDialog(this, "Выберите папку установки, отличную от текущей папки программы.", "LIMG Studio", JOptionPane.WARNING_MESSAGE);
                return;
            }
            log.setLength(0); logArea.setText("");
            failed = false;
            busy.set(true);
            showPage("progress");
            Thread t = new Thread(() -> {
                try {
                    performInstall(o, (text, pct) -> SwingUtilities.invokeLater(() -> {
                        progress.setValue(Math.max(0, Math.min(100, pct)));
                        progress.setString(text);
                        logArea.append(text + "\n");
                        logArea.setCaretPosition(logArea.getDocument().getLength());
                    }), log);
                    SwingUtilities.invokeLater(() -> {
                        busy.set(false);
                        done = true;
                        String userChoice = queryRegValue("HKCU\\Software\\Classes\\.limg\\UserChoice", "ProgId");
                        String msg = "<html><div style='font-family:Segoe UI;font-size:13px;color:#2c3e50'>" +
                                "<b>LIMG Studio установлена.</b><br><br>" +
                                "Папка: " + escapeHtml(o.targetDir.getAbsolutePath()) + "<br>" +
                                "Java: " + escapeHtml(String.valueOf(findJavaw(o.targetDir))) + "<br><br>" +
                                "Исходную скачанную папку можно удалить. .limg открываются двойным кликом, " +
                                "студия доступна в меню «Пуск».";
                        if (o.associate && userChoice != null && !PROG_ID.equalsIgnoreCase(userChoice.trim())) {
                            msg += "<br><br><b>Внимание:</b> Windows назначила другую программу для .limg (" + escapeHtml(userChoice.trim()) +
                                    "). Один раз выберите LIMG Studio вручную: ПКМ по .limg → Открыть с помощью → Всегда.";
                        }
                        msg += "</div></html>";
                        ((JLabel) ((JPanel) pages.getComponent(3)).getClientProperty("doneLabel")).setText(msg);
                        showPage("done");
                    });
                } catch (Exception ex) {
                    ex.printStackTrace();
                    log.append("ERROR: ").append(ex).append('\n');
                    SwingUtilities.invokeLater(() -> {
                        busy.set(false);
                        failed = true;
                        logArea.setText(log.toString());
                        progress.setString("Ошибка установки");
                        btnBack.setEnabled(true); btnNext.setEnabled(true); btnNext.setText("Повторить");
                        JOptionPane.showMessageDialog(Wizard.this,
                                "Не удалось завершить установку:\n" + ex.getMessage() + "\n\nПодробности в окне журнала.",
                                "Ошибка установки", JOptionPane.ERROR_MESSAGE);
                    });
                }
            }, "limg-install");
            t.setDaemon(true);
            t.start();
        }

        private static String escapeHtml(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
