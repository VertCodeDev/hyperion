package dev.vertcode.hyperion.pack.armor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Compile the patched shaders the way the 26.3 client does: with shaderc, for Vulkan 1.2, with
 * uniforms bound automatically. A shader that fails here fails the client's resource reload, and
 * the whole pack with it.
 *
 * <p>Needs {@code glslc} (shaderc) on the path, and skips without it. The test on vanilla's own
 * shaders also needs a 26.3 client jar: set {@code HYPERION_CLIENT_JAR}, or have the launcher's
 * copy installed.
 */
class ShaderCompileTest {

    private static final String VERSION = "26.3";
    private static final String CORE = "assets/minecraft/shaders/core/";
    private static final String INCLUDE = "assets/minecraft/shaders/include/";
    private static final long TIMEOUT_SECONDS = 60;

    // The defines 26.3's RenderPipelines builds core/entity with, one pipeline's worth per line.
    private static final List<List<String>> DEFINES = List.of(
            List.of(),
            List.of("ALPHA_CUTOUT=0.1"),
            List.of("ALPHA_CUTOUT=0.1", "PER_FACE_LIGHTING"),
            List.of("ALPHA_CUTOUT=0.1", "NO_CARDINAL_LIGHTING"),
            List.of("ALPHA_CUTOUT=0.1", "NO_OVERLAY"),
            List.of("ALPHA_CUTOUT=0.1", "EMISSIVE", "NO_OVERLAY"),
            List.of("ALPHA_CUTOUT=0.1", "EMISSIVE", "NO_CARDINAL_LIGHTING", "NO_OVERLAY"),
            List.of("APPLY_TEXTURE_MATRIX", "ALPHA_CUTOUT=0.1"),
            List.of("GLINT", "APPLY_TEXTURE_MATRIX", "NO_OVERLAY"),
            List.of("DISSOLVE", "ALPHA_CUTOUT=0.1"),
            List.of("OIT_ALPHA_ONLY", "ALPHA_CUTOUT=0.1"),
            List.of("OIT_ADDITIVE", "NO_OVERLAY")
    );

    @TempDir
    Path folder;

    @Test
    void compilesTheVertexShaderForVulkan() throws IOException, InterruptedException {
        Optional<String> glslc = glslc();
        assumeTrue(glslc.isPresent(), "glslc is not installed");

        String patched = ShaderPatcher.armorVertex(ShaderSamples.VERTEX_LOCATED, 32f).orElseThrow();
        Path file = this.folder.resolve("entity.vert");
        Files.writeString(file, patched);

        Result result = compile(glslc.get(), file, this.folder, List.of());
        assertEquals(0, result.exit(), result.output());
    }

    @Test
    void compilesWithVanillasOwnEntityShaders() throws IOException, InterruptedException {
        Optional<String> glslc = glslc();
        Optional<Path> jar = clientJar();
        assumeTrue(glslc.isPresent(), "glslc is not installed");
        assumeTrue(jar.isPresent(), "no " + VERSION + " client jar found");

        Path includes = Files.createDirectories(this.folder.resolve("include"));
        String vertex;
        String fragment;
        try (ZipFile zip = new ZipFile(jar.get().toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith(INCLUDE) && name.endsWith(".glsl")) {
                    Files.writeString(includes.resolve(name.substring(INCLUDE.length())), local(text(zip, name)));
                }
            }

            vertex = text(zip, CORE + "entity.vsh");
            fragment = text(zip, CORE + "entity.fsh");
        }

        String patchedVertex = ShaderPatcher.armorVertex(vertex, 32f).orElseThrow();
        String patchedFragment = ShaderPatcher.armorFragment(fragment, vertex).orElseThrow();
        List<String> failures = new ArrayList<>();
        int compared = 0;
        for (List<String> defines : DEFINES) {
            for (String[] stage : new String[][]{{"vert", vertex, patchedVertex}, {"frag", fragment, patchedFragment}}) {
                Path original = this.folder.resolve("vanilla." + stage[0]);
                Path patched = this.folder.resolve("hyperion." + stage[0]);
                Files.writeString(original, local(stage[1]));
                Files.writeString(patched, local(stage[2]));
                if (compile(glslc.get(), original, includes, defines).exit() != 0) {
                    // A define set vanilla itself does not build alone tells nothing about Hyperion.
                    continue;
                }

                compared++;
                Result result = compile(glslc.get(), patched, includes, defines);
                if (result.exit() != 0) {
                    failures.add(stage[0] + " " + defines + ":\n" + result.output());
                }
            }
        }

        assertTrue(compared > 0, "vanilla compiled under none of the define sets");
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /**
     * Point vanilla's {@code <minecraft:name.glsl>} includes at plain files in one folder.
     *
     * @param source the shader
     * @return the shader with local includes
     */
    private static String local(final String source) {
        return source.replace("<minecraft:", "<");
    }

    private static String text(final ZipFile zip, final String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        assertTrue(entry != null, "the client jar has no " + name);
        try (InputStream stream = zip.getInputStream(entry)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Result compile(final String glslc, final Path file, final Path includes, final List<String> defines)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(glslc, "--target-env=vulkan1.2", "-fauto-bind-uniforms",
                "-I" + includes, "-o", "-"));
        defines.forEach(define -> command.add("-D" + define));
        command.add(file.toString());

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        assertTrue(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS), "glslc took too long");
        String text = new String(output, StandardCharsets.UTF_8);
        // On success the output is the SPIR-V binary; only an error's text is worth reading.
        return new Result(process.exitValue(), process.exitValue() == 0 ? "" : text);
    }

    private static Optional<String> glslc() {
        String path = System.getenv("PATH");
        Stream<String> folders = Stream.concat(
                path == null ? Stream.empty() : Stream.of(path.split(java.io.File.pathSeparator)),
                Stream.of("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"));
        return folders.map(folder -> Path.of(folder, "glslc"))
                .filter(Files::isExecutable)
                .map(Path::toString)
                .findFirst();
    }

    private static Optional<Path> clientJar() {
        String configured = System.getenv("HYPERION_CLIENT_JAR");
        String home = System.getProperty("user.home");
        String appData = System.getenv("APPDATA");
        List<Path> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank()) {
            candidates.add(Path.of(configured));
        }

        candidates.add(Path.of(home, "Library", "Application Support", "minecraft", "versions", VERSION, VERSION + ".jar"));
        candidates.add(Path.of(home, ".minecraft", "versions", VERSION, VERSION + ".jar"));
        if (appData != null) {
            candidates.add(Path.of(appData, ".minecraft", "versions", VERSION, VERSION + ".jar"));
        }

        return candidates.stream().filter(Files::isRegularFile).findFirst();
    }

    private record Result(int exit, String output) {
    }
}
