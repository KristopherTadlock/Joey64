import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The release check both packages share (item 14 section 5), moved out of
 * :app's build script: a bundled core/driver/library whose md5 is not the
 * recorded one refuses to ship, a joey64-core without the netplay
 * environment names refuses, unlisted driver files refuse, and (Linux)
 * every bundled component needs a licence file and no Android-only file
 * may be in the tree. :app and :linuxApp configure it with their files;
 * the messages are Android's originals.
 *
 * File/dir properties are @Internal on purpose: a missing core must reach
 * the action and fail with the release-check message below, not with
 * Gradle's input-validation error. The task declares no outputs, so it
 * always runs.
 */
public abstract class BundledFileCheck extends DefaultTask {
    /** "path|md5-or-empty|record-name" lines; empty md5 = presence only, "?" = record has no md5. */
    @Input public abstract ListProperty<String> getMd5Checks();
    /** "path|sha256-or-?|record-name" lines (librashader's recorded hash). */
    @Input public abstract ListProperty<String> getSha256Checks();
    @Internal public abstract RegularFileProperty getCoreFile();
    @Input public abstract Property<Boolean> getRequireNetplay();
    @Internal public abstract RegularFileProperty getCoreVersionFile();
    @Internal public abstract RegularFileProperty getOtherCoreVersionFile();
    @Internal public abstract DirectoryProperty getListedOnlyDir();
    @Input public abstract ListProperty<String> getListedOnlyNames();
    @Input public abstract Property<String> getListedOnlyRecord();
    @Input public abstract Property<String> getListedOnlyHint();
    @Internal public abstract DirectoryProperty getLicenceDir();
    @Input public abstract ListProperty<String> getLicenceFiles();
    @Input public abstract ListProperty<String> getForbiddenPaths();
    @Input public abstract Property<String> getSuccessMessage();

    public BundledFileCheck() {
        getRequireNetplay().convention(false);
        getListedOnlyRecord().convention("bundled.json");
        getListedOnlyHint().convention("assets/drivers");
        getSuccessMessage().convention("Release check passed");
    }

    @TaskAction
    public void check() {
        List<String> problems = checkTree(
            getMd5Checks().get(), getSha256Checks().get(),
            getCoreFile().isPresent() ? getCoreFile().get().getAsFile() : null,
            getRequireNetplay().get(),
            getCoreVersionFile().isPresent() ? getCoreVersionFile().get().getAsFile() : null,
            getOtherCoreVersionFile().isPresent() ? getOtherCoreVersionFile().get().getAsFile() : null,
            getListedOnlyDir().isPresent() ? getListedOnlyDir().get().getAsFile() : null,
            new java.util.HashSet<>(getListedOnlyNames().get()),
            getListedOnlyRecord().get(), getListedOnlyHint().get(),
            getLicenceDir().isPresent() ? getLicenceDir().get().getAsFile() : null,
            getLicenceFiles().get(), getForbiddenPaths().get());
        if (!problems.isEmpty())
            throw new GradleException("Release check:\n  " + String.join("\n  ", problems));
        getLogger().lifecycle(getSuccessMessage().get());
    }

    public static String digest(File f, String algorithm) {
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            try (InputStream in = Files.newInputStream(f.toPath())) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new GradleException("cannot hash " + f + ": " + e.getMessage(), e);
        }
    }
    public static String md5(File f) { return digest(f, "MD5"); }
    public static String sha256(File f) { return digest(f, "SHA-256"); }

    /** A core-version record's fields ("repo:", "branch:", "commit:", "md5:", ...). */
    public static Map<String, String> parseRecord(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            int at = line.indexOf(':');
            if (at <= 0 || line.startsWith("#")) continue;
            out.put(line.substring(0, at).trim(), line.substring(at + 1).trim());
        }
        return out;
    }

    private static void expect(List<String> problems, File f, String want, String from, String algo) {
        if (!f.isFile()) { problems.add("missing: " + f); return; }
        if (want == null || want.isEmpty()) return;
        String got = digest(f, algo);
        String label = algo.equals("MD5") ? "md5" : "sha256";
        if (!got.equals(want.toLowerCase()))
            problems.add(f + ": " + label + " " + got + ", " + from + " says " + want);
    }

    private static void hashChecks(List<String> problems, List<String> specs, String algo) {
        String label = algo.equals("MD5") ? "md5" : "sha256";
        for (String spec : specs) {
            String[] parts = spec.split("\\|", 3);
            File file = new File(parts[0]);
            String want = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null;
            String from = parts.length > 2 ? parts[2] : "the record";
            if ("?".equals(want)) {
                if (!file.isFile()) problems.add("missing: " + file);
                else problems.add(from + " has no " + label + " for " + file.getName());
            } else {
                expect(problems, file, want, from, algo);
            }
        }
    }

    public static List<String> checkTree(
            List<String> md5Checks, List<String> sha256Checks, File core, boolean requireNetplay,
            File coreVersion, File otherCoreVersion, File listedOnlyDir, Set<String> listedOnlyNames,
            String listedOnlyRecord, String listedOnlyHint, File licenceDir,
            List<String> licenceFiles, List<String> forbiddenPaths) {
        List<String> problems = new ArrayList<>();
        hashChecks(problems, md5Checks, "MD5");
        hashChecks(problems, sha256Checks, "SHA-256");
        // Netplay needs the core's netplay branch (Android's check and message).
        if (requireNetplay && core != null && core.isFile()) {
            String text;
            try { text = new String(Files.readAllBytes(core.toPath()), StandardCharsets.ISO_8859_1); }
            catch (IOException e) { throw new GradleException("cannot read " + core, e); }
            for (String env : new String[]{"N64_NETPLAY", "N64_NETPLAY_KEY"}) {
                if (!Pattern.compile("\\b" + env + "\\b").matcher(text).find()) {
                    problems.add(core + ": the core doesn't read " + env +
                        " (no netplay: bundle a core with the netplay branch)");
                }
            }
        }
        // One core version on both platforms when both cores are of one
        // repository; a fork's own joey64-core has commits of its own. The
        // stock-core fallback record carries "netplay: no" instead.
        if (coreVersion != null && otherCoreVersion != null) {
            if (!coreVersion.isFile()) {
                problems.add("missing: " + coreVersion);
            } else {
                Map<String, String> mine = parseRecord(read(coreVersion));
                Map<String, String> other = otherCoreVersion.isFile()
                    ? parseRecord(read(otherCoreVersion)) : Collections.emptyMap();
                String repo = mine.getOrDefault("repo", "");
                if (repo.endsWith("/joey64-core")) {
                    if (repo.equals(other.getOrDefault("repo", repo))) for (String field : new String[]{"branch", "commit"}) {
                        String a = firstWord(mine.get(field));
                        String b = firstWord(other.get(field));
                        if (a != null && b != null && !a.equals(b)) {
                            problems.add(coreVersion.getName() + ": " + field + " " + a + ", " +
                                otherCoreVersion.getName() + " says " + b +
                                " (both platforms ship one core version)");
                        }
                    }
                } else if (!repo.isEmpty()) {
                    if (!"no".equals(mine.get("netplay"))) {
                        problems.add(coreVersion.getName() + ": a fallback core record " +
                            "must carry \"netplay: no\"");
                    }
                }
            }
        }
        if (listedOnlyDir != null && listedOnlyDir.isDirectory()) {
            try (Stream<java.nio.file.Path> walk = Files.walk(listedOnlyDir.toPath())) {
                walk.filter(Files::isRegularFile).sorted().forEach(p -> {
                    String rel = listedOnlyDir.toPath().relativize(p).toString().replace('\\', '/');
                    if (!listedOnlyNames.contains(rel)) {
                        problems.add("not in " + listedOnlyRecord + ", would ship: " + p.toFile() +
                            " (move it out of " + listedOnlyHint + ")");
                    }
                });
            } catch (IOException e) { throw new GradleException("cannot walk " + listedOnlyDir, e); }
        }
        if (licenceDir != null) {
            for (String name : licenceFiles) {
                File f = new File(licenceDir, name);
                if (!f.isFile()) problems.add("missing licence file: " + f);
            }
        }
        for (String path : forbiddenPaths) {
            File f = new File(path);
            if (f.exists()) problems.add("Android-only file in the Linux package: " + f);
        }
        return problems;
    }

    private static String read(File f) {
        try { return Files.readString(f.toPath()); }
        catch (IOException e) { throw new GradleException("cannot read " + f, e); }
    }
    private static String firstWord(String s) {
        if (s == null) return null;
        int at = s.indexOf(' ');
        return at < 0 ? s : s.substring(0, at);
    }
}
