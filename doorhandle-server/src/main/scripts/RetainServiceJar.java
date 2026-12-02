import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipException;

/** JDK source-file launcher, called after Spring Boot has repackaged the server. */
class RetainServiceJar {
    public static void main(String[] args) throws IOException {
        Path current = Path.of(args[0]);
        String group = args[1];
        String artifact = args[2];
        String version = args[3];
        if (!Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing packaged service JAR: " + current);
        }
        try (var jar = new JarFile(current.toFile())) {
            var manifest = jar.getManifest();
            var attributes = manifest == null ? new Attributes() : manifest.getMainAttributes();
            if (!version.equals(artifactVersion(jar, group, artifact))
                    || !hasClass(jar, "", attributes.getValue(Attributes.Name.MAIN_CLASS))
                    || !hasClass(jar, "BOOT-INF/classes/", attributes.getValue("Start-Class"))) {
                throw new IOException("Invalid packaged service JAR: " + current);
            }
        }

        String currentName = current.getFileName().toString();
        var published = Files.getLastModifiedTime(current);
        try (var siblings = Files.newDirectoryStream(current.getParent())) {
            for (Path sibling : siblings) {
                String name = sibling.getFileName().toString();
                String jarName = name.endsWith(".jar.original") ? name.substring(0, name.length() - ".original".length()) : name;
                if (name.equals(currentName) || !jarName.endsWith(".jar")) continue;
                if (!jarName.startsWith(artifact + "-") && !jarName.equals(currentName)) continue;
                try {
                    var before = Files.readAttributes(sibling, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!before.isRegularFile() || before.lastModifiedTime().compareTo(published) > 0) continue;
                    try (var jar = new JarFile(sibling.toFile())) {
                        String prior = artifactVersion(jar, group, artifact);
                        if (prior == null) continue;
                        boolean primary = jarName.equals(artifact + "-" + prior + ".jar");
                        boolean currentOriginal = jarName.equals(currentName) && version.equals(prior);
                        if (!primary && !currentOriginal) continue;
                    }
                    var after = Files.readAttributes(sibling, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!Objects.equals(before.fileKey(), after.fileKey()) || before.size() != after.size()
                            || !before.lastModifiedTime().equals(after.lastModifiedTime())) continue;
                    if (Files.deleteIfExists(sibling)) System.out.println("Removed superseded service JAR: " + name);
                } catch (ZipException | NoSuchFileException ignored) {
                    // Another build removed the file, or its contents cannot establish ownership.
                }
            }
        }
    }

    private static boolean hasClass(JarFile jar, String prefix, String name) {
        if (name == null) return false;
        var entry = jar.getJarEntry(prefix + name.replace('.', '/') + ".class");
        return entry != null && entry.getSize() > 0;
    }

    private static String artifactVersion(JarFile jar, String group, String artifact) throws IOException {
        var entry = jar.getJarEntry("META-INF/maven/" + group + "/" + artifact + "/pom.properties");
        if (entry == null) return null;
        var properties = new Properties();
        try (var input = jar.getInputStream(entry)) {
            properties.load(input);
        }
        return group.equals(properties.getProperty("groupId")) && artifact.equals(properties.getProperty("artifactId"))
                ? properties.getProperty("version") : null;
    }
}
