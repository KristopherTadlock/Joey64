import static org.junit.Assert.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.*;

public class BundledFileCheckTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File file(String name, String text) throws Exception {
        File f = tmp.newFile(name); Files.writeString(f.toPath(), text); return f;
    }
    private List<String> check(List<String> md5, List<String> sha, File core, boolean net,
            File cv, File other, File listed, Set<String> names, File lic, List<String> licFiles,
            List<String> forbidden) {
        return BundledFileCheck.checkTree(md5, sha, core, net, cv, other, listed, names,
            "bundled.json", "assets/drivers", lic, licFiles, forbidden);
    }
    private List<String> md5Only(List<String> md5) {
        return check(md5, List.of(), null, false, null, null, null, Set.of(), null, List.of(), List.of());
    }
    @Test public void wrongMd5AndMissingFailWithAndroidsMessage() throws Exception {
        File core = file("core.so", "core bytes");
        List<String> p = md5Only(List.of(
            core.getAbsolutePath() + "|00000000000000000000000000000000|core-version.txt",
            new File(tmp.getRoot(), "nope.so").getAbsolutePath() + "|abc|bundled.json"));
        assertTrue(p.stream().anyMatch(s -> s.contains("md5") && s.contains("core-version.txt says")));
        assertTrue(p.stream().anyMatch(s -> s.startsWith("missing:")));
    }
    @Test public void correctMd5PassesAndPresenceOnlyPasses() throws Exception {
        File core = file("core.so", "core bytes");
        assertEquals(List.of(), md5Only(List.of(
            core.getAbsolutePath() + "|" + BundledFileCheck.md5(core) + "|core-version.txt",
            core.getAbsolutePath() + "||presence")));
    }
    @Test public void sha256CheckAndMissingRecord() throws Exception {
        File lib = file("lib.so", "bytes");
        assertEquals(List.of(), check(List.of(),
            List.of(lib.getAbsolutePath() + "|" + BundledFileCheck.sha256(lib) + "|lib.so.sha256"),
            null, false, null, null, null, Set.of(), null, List.of(), List.of()));
        List<String> p = check(List.of(),
            List.of(lib.getAbsolutePath() + "|?|lib.so.sha256"),
            null, false, null, null, null, Set.of(), null, List.of(), List.of());
        assertTrue(p.get(0).contains("has no sha256"));
    }
    @Test public void coreWithoutNetplayNamesFails() throws Exception {
        File core = file("core.so", "N64_NETPLAY only");
        List<String> p = check(List.of(), List.of(), core, true, null, null, null, Set.of(), null, List.of(), List.of());
        assertEquals(1, p.size()); assertTrue(p.get(0).contains("N64_NETPLAY_KEY"));
        File good = file("good.so", "env N64_NETPLAY and N64_NETPLAY_KEY here");
        assertEquals(List.of(), check(List.of(), List.of(), good, true, null, null, null, Set.of(), null, List.of(), List.of()));
    }
    @Test public void unlistedDriverFileFails() throws Exception {
        File drivers = tmp.newFolder("drivers");
        Files.writeString(new File(drivers, "listed.so").toPath(), "x");
        Files.writeString(new File(drivers, "stray.so").toPath(), "x");
        List<String> p = check(List.of(), List.of(), null, false, null, null, drivers,
            Set.of("listed.so"), null, List.of(), List.of());
        assertEquals(1, p.size());
        assertTrue(p.get(0).contains("not in bundled.json, would ship"));
        assertTrue(p.get(0).contains("move it out of assets/drivers"));
    }
    @Test public void linuxCoreRecordMustMatchAndroids() throws Exception {
        File android = file("core-version.txt",
            "repo: JoeysRetroHandhelds/joey64-core\nbranch: main\ncommit: abc123 2026-01-01 x\nmd5: aa\n");
        File linux = file("core-version-linux.txt",
            "repo: JoeysRetroHandhelds/joey64-core\nbranch: main\ncommit: def456 2026-01-02 y\nmd5: bb\n");
        List<String> p = check(List.of(), List.of(), null, false, linux, android, null, Set.of(), null, List.of(), List.of());
        assertTrue(p.stream().anyMatch(s -> s.contains("commit") && s.contains("one core version")));
        File matching = file("core-version-linux2.txt",
            "repo: JoeysRetroHandhelds/joey64-core\nbranch: main\ncommit: abc123 2026-01-01 x\nmd5: bb\n");
        assertEquals(List.of(), check(List.of(), List.of(), null, false, matching, android, null, Set.of(), null, List.of(), List.of()));
    }
    @Test public void aForksOwnCoreMayBeAtAnotherCommit() throws Exception {
        File android = file("core-version.txt",
            "repo: JoeysRetroHandhelds/joey64-core\nbranch: main\ncommit: abc123 2026-01-01 x\nmd5: aa\n");
        File fork = file("core-version-linux.txt",
            "repo: KristopherTadlock/joey64-core\nbranch: gl\ncommit: def456 2026-01-02 y\nmd5: bb\n");
        assertEquals(List.of(), check(List.of(), List.of(), null, false, fork, android, null, Set.of(), null, List.of(), List.of()));
    }
    @Test public void fallbackRecordNeedsNetplayNo() throws Exception {
        File android = file("core-version.txt", "repo: JoeysRetroHandhelds/joey64-core\n");
        File fallback = file("core-version-linux.txt",
            "repo: libretro/mupen64plus-libretro-nx\nbranch: master\ncommit: abc\nmd5: bb\n");
        assertTrue(check(List.of(), List.of(), null, false, fallback, android, null, Set.of(), null, List.of(), List.of())
            .stream().anyMatch(s -> s.contains("netplay: no")));
        File good = file("core-version-linux3.txt",
            "repo: libretro/mupen64plus-libretro-nx\nnetplay: no\nmd5: bb\n");
        assertEquals(List.of(), check(List.of(), List.of(), null, false, good, android, null, Set.of(), null, List.of(), List.of()));
    }
    @Test public void missingLicenceAndForbiddenFileFail() throws Exception {
        File licences = tmp.newFolder("licenses");
        Files.writeString(new File(licences, "gpl-2.0.txt").toPath(), "x");
        File stray = file("libc++_shared.so", "x");
        List<String> p = check(List.of(), List.of(), null, false, null, null, null, Set.of(),
            licences, List.of("gpl-2.0.txt", "sdl2.txt"), List.of(stray.getAbsolutePath()));
        assertTrue(p.stream().anyMatch(s -> s.contains("missing licence file") && s.contains("sdl2.txt")));
        assertTrue(p.stream().anyMatch(s -> s.contains("Android-only file")));
    }
}
