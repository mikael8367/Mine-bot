"""JVM behavioral checks for profile compatibility and multi-mod references.

BotProfile itself is compiled from production source. A tiny Uri shim replaces only
Android's parser; ProfileStore's persistence paths are checked against production source.
"""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = Path("/tmp/mikael-jdk17/bin")
JAVAC = str(JAVA / "javac") if (JAVA / "javac").exists() else shutil.which("javac")
RUNTIME = str(JAVA / "java") if (JAVA / "java").exists() else shutil.which("java")


class ProfileCompatibilityTests(unittest.TestCase):
    def test_botprofile_real_source_and_store_compatibility_contract(self):
        self.assertTrue(JAVAC and RUNTIME, "JDK 17/java compiler is required")
        with tempfile.TemporaryDirectory(prefix="minebot-profile-tests-") as temp:
            temp = Path(temp)
            (temp / "android/net").mkdir(parents=True)
            (temp / "android/net/Uri.java").write_text(r'''package android.net;
public final class Uri {
    private final java.net.URI value;
    private Uri(java.net.URI value) { this.value = value; }
    public static Uri parse(String text) {
        try { return new Uri(new java.net.URI(text)); }
        catch (java.net.URISyntaxException e) { return new Uri(java.net.URI.create("invalid:")); }
    }
    public String getScheme() { return value.getScheme(); }
    public String getAuthority() { return value.getAuthority(); }
}
''')
            (temp / "ProfileCompatibilityHarness.java").write_text(r'''import com.mikael.minebot.BotProfile;
import java.util.*;
public final class ProfileCompatibilityHarness {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
    private static void rejects(Runnable action, String why) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(why);
    }
    public static void main(String[] args) {
        String id1 = "11111111-1111-4111-8111-111111111111";
        String id2 = "22222222-2222-4222-8222-222222222222";
        BotProfile oldFormat = new BotProfile(id1, "OldBot", "localhost", 25565, "");
        check("JAVA".equals(oldFormat.edition), "legacy constructor defaults to JAVA");
        check(!oldFormat.autoReconnect && oldFormat.modJarUris.isEmpty(), "legacy options default safely");

        List<String> selected = new ArrayList<>(Arrays.asList(
            "content://mods/alpha.jar", "content://mods/beta.jar", "content://mods/alpha.jar"));
        BotProfile javaProfile = new BotProfile(id1, "ModBot_1", "example.org", 25566,
            "1.20.4", "JAVA", true, selected);
        selected.clear();
        check(javaProfile.modJarUris.size() == 2, "multiple mod URIs retained once each");
        check(javaProfile.modJarUris.get(0).endsWith("alpha.jar")
            && javaProfile.modJarUris.get(1).endsWith("beta.jar"), "URI order retained");
        boolean immutable = false;
        try { javaProfile.modJarUris.add("content://mods/gamma.jar"); }
        catch (UnsupportedOperationException expected) { immutable = true; }
        check(immutable, "URI list immutable");
        BotProfile second = new BotProfile(id2, "Bedrock Player", "example.org", 19132,
            "1.21", "BEDROCK");
        check(!javaProfile.id.equals(second.id) && javaProfile.port != second.port,
            "independent profiles coexist with separate IDs and ports");
        rejects(() -> new BotProfile(id1, "Bad Name", "host", 25565, "1.20", "JAVA"),
            "Java names reject spaces");
        rejects(() -> new BotProfile(id1, "Bot", "host", 25565, "1.20", "JAVA", false,
            Collections.singletonList("file:///tmp/mod.jar")), "only content URIs accepted");
        System.out.println("PASS: legacy defaults, independent profiles, multi-mod URI handling, immutability, edition validation");
    }
}
''')
            classes = temp / "classes"
            classes.mkdir()
            subprocess.run([JAVAC, "-source", "17", "-target", "17", "-d", str(classes),
                str(temp / "android/net/Uri.java"),
                str(ROOT / "app/src/main/java/com/mikael/minebot/BotProfile.java"),
                str(temp / "ProfileCompatibilityHarness.java")], check=True, capture_output=True, text=True)
            result = subprocess.run([RUNTIME, "-cp", str(classes), "ProfileCompatibilityHarness"],
                capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("PASS:", result.stdout)

        store = (ROOT / "app/src/main/java/com/mikael/minebot/ProfileStore.java").read_text()
        self.assertIn('String edition = hasEdition ? requireJsonString(object, "edition") : "JAVA";', store)
        self.assertIn('Object reconnectValue = hasReconnect ? object.get("autoReconnect") : Boolean.FALSE;', store)
        self.assertIn('if (hasModJars) {', store)
        self.assertIn('JSONArray jarArray = object.getJSONArray("modJarUris");', store)
        self.assertIn('for (String uri : profile.modJarUris) modJars.put(uri);', store)


if __name__ == "__main__":
    unittest.main(verbosity=2)
