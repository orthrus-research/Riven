package cc.orthrus.riven;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarFile;

/**
 * The built production jar holds what the client needs to show Riven's names: a root pack.mcmeta of
 * format 3 (without one the jar is read as an older pack, which looks for lang/en_US.lang) and
 * lang/en_us.lang. The argument is the folder of built jars.
 */
public final class JarCheck {
    private JarCheck() {}

    public static void main(String[] args) throws IOException {
        File[] jars =
                new File(args[0])
                        .listFiles(
                                (dir, name) -> name.matches("riven-\\d.*(?<!-mcp|-sources)\\.jar"));
        if (jars == null || jars.length == 0) throw new AssertionError("No jar in " + args[0]);
        for (File file : jars) {
            try (JarFile jar = new JarFile(file)) {
                if (jar.getEntry("assets/riven/lang/en_us.lang") == null)
                    throw new AssertionError("No lang/en_us.lang in " + file);
                var meta = jar.getEntry("pack.mcmeta");
                if (meta == null) throw new AssertionError("No pack.mcmeta in " + file);
                try (var in =
                        new InputStreamReader(jar.getInputStream(meta), StandardCharsets.UTF_8)) {
                    int format =
                            new Gson()
                                    .fromJson(in, JsonObject.class)
                                    .getAsJsonObject("pack")
                                    .get("pack_format")
                                    .getAsInt();
                    if (format != 3)
                        throw new AssertionError("pack_format " + format + " in " + file);
                }
            }
            System.out.println("The jar's names load: " + file.getName());
        }
        System.exit(0);
    }
}
