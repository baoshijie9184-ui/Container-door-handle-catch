package com.ruanzhu.doorhandle.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import static org.assertj.core.api.Assertions.assertThat;

class ServiceJarRetentionTest {
    @TempDir Path output;

    @Test void removesOnlyThisServicesSupersededPrimaryPackages() throws Exception {
        Path old = archive("doorhandle-server-1.jar", "doorhandle-server", "1", true);
        Path thin = archive("doorhandle-server-2.jar.original", "doorhandle-server", "2", false);
        Path attached = archive("doorhandle-server-1-tests.jar", "doorhandle-server", "1", false);
        Path other = archive("doorhandle-server-worker-1.jar", "doorhandle-server-worker", "1", true);
        Path misnamed = archive("doorhandle-server-3.jar", "unrelated", "3", true);
        Path current = archive("doorhandle-server-2.jar", "doorhandle-server", "2", true);

        assertThat(clean(current)).isZero();
        assertThat(old).doesNotExist();
        assertThat(thin).doesNotExist();
        for (Path retained : new Path[]{current, attached, other, misnamed}) assertThat(retained).exists();
        assertThat(clean(current)).isZero();
    }

    @Test void anIncompleteReplacementPreservesThePreviousVersion() throws Exception {
        Path old = archive("doorhandle-server-1.jar", "doorhandle-server", "1", true);
        Path incomplete = archive("doorhandle-server-2.jar", "doorhandle-server", "2", false);
        assertThat(clean(incomplete)).isNotZero();
        assertThat(old).exists();
    }

    private int clean(Path current) throws Exception {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "src/main/scripts/RetainServiceJar.java", current.toString(), "com.ruanzhu", "doorhandle-server", "2")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().waitFor();
    }

    private Path archive(String name, String artifact, String version, boolean executable) throws Exception {
        Path path = output.resolve(name);
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (executable) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "example.Launcher");
            manifest.getMainAttributes().putValue("Start-Class", "example.Application");
        }
        try (var jar = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            jar.putNextEntry(new JarEntry("META-INF/maven/com.ruanzhu/" + artifact + "/pom.properties"));
            jar.write(("groupId=com.ruanzhu\nartifactId=" + artifact + "\nversion=" + version + "\n").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            if (executable) {
                for (String entry : new String[]{"example/Launcher.class", "BOOT-INF/classes/example/Application.class"}) {
                    jar.putNextEntry(new JarEntry(entry));
                    jar.write(1);
                    jar.closeEntry();
                }
            }
        }
        return path;
    }
}
