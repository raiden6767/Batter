package com.batter.inspector;

import static org.junit.Assert.*;
import java.nio.file.*;
import java.util.regex.*;
import org.junit.Test;

/** Android creates every manifest component by reflection, which fails for a non-public class: the process crashes on each start. Never ship one. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class) @org.robolectric.annotation.Config(sdk = 34)
public class ComponentsTest {
    @Test public void everyManifestComponentIsAPublicClassWithADefaultConstructor() throws Exception {
        String m = new String(Files.readAllBytes(Paths.get("src/main/AndroidManifest.xml")), "UTF-8");
        Matcher x = Pattern.compile("<(activity|service|receiver|provider|application)[^>]*android:name=\"\\.([A-Za-z]+)\"").matcher(m); int n = 0;
        while (x.find()) {
            Class<?> c = Class.forName("com.batter.inspector." + x.group(2)); n++;
            assertTrue(c.getSimpleName() + " must be public", java.lang.reflect.Modifier.isPublic(c.getModifiers()));
            assertTrue(c.getSimpleName() + " needs a public no-arg constructor", java.lang.reflect.Modifier.isPublic(c.getConstructor().getModifiers()));
        }
        assertTrue("found the components", n >= 10);
    }

    @Test public void crashesAreRecordedForTheNextLaunch() {
        android.content.Context c = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        Sys.recordCrash(c, "test", new IllegalStateException("boom"));
        String s = P.s(c, "crash"); assertTrue(s.contains("IllegalStateException") && s.contains("boom") && s.contains("test"));
    }
}
