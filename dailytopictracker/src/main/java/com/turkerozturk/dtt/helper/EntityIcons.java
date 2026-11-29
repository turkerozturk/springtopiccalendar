package com.turkerozturk.dtt.helper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.JarURLConnection;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Component
public final class EntityIcons {
    public static final String ENABLED_KEY = "ui.entityIcons.enabled";

    private static final int PAGE_SIZE = 72;
    private static final int MAX_CUSTOM_BYTES = 256 * 1024;
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,79}");
    private static final Pattern CUSTOM_FILE = Pattern.compile("[a-z0-9][a-z0-9-]{0,79}\\.(svg|png|webp)");
    private static final MediaType SVG = MediaType.valueOf("image/svg+xml");

    private final Path customDirectory;
    private final Map<String, Asset> builtIn;
    private final List<IconSet> sets = List.of(
            new IconSet("fa", "Font Awesome"),
            new IconSet("tabler", "Tabler Outline"),
            new IconSet("tabler-filled", "Tabler Filled"),
            new IconSet("box", "Boxicons Regular"),
            new IconSet("box-solid", "Boxicons Solid"),
            new IconSet("custom", "Custom"));

    public EntityIcons(@Value("${dtt.icons.custom-directory:custom-icons}") String directory) throws IOException {
        customDirectory = Path.of(directory).toAbsolutePath().normalize();
        var catalog = new LinkedHashMap<String, Asset>();
        buildCatalog().forEach((key, label) -> catalog.put(key, new Asset(new Icon(key, label, "fa"), null, null)));

        loadSvgSet(catalog, "tabler", "tabler__icons/3.53.0", "icons/outline", "");
        loadSvgSet(catalog, "tabler-filled", "tabler__icons/3.53.0", "icons/filled", "");
        loadSvgSet(catalog, "box", "boxicons/2.1.4", "svg/regular", "bx-");
        loadSvgSet(catalog, "box-solid", "boxicons/2.1.4", "svg/solid", "bxs-");
        builtIn = Collections.unmodifiableMap(catalog);
    }

    private static void loadSvgSet(Map<String, Asset> catalog, String set, String packagePath,
                                   String directory, String prefix) throws IOException {
        String root = "META-INF/resources/webjars/" + packagePath;
        String paths = root + "/" + directory + "/";
        // WebJars can omit directory entries. Locate the jar via a known file in each package.
        var license = new ClassPathResource(root + "/LICENSE");
        var connection = license.getURL().openConnection();
        var found = new TreeMap<String, Asset>();
        List<String> names;
        if (connection instanceof JarURLConnection archive) {
            archive.setUseCaches(false);
            try (var jar = archive.getJarFile()) {
                names = jar.stream().map(JarEntry::getName).filter(path -> path.startsWith(paths))
                        .map(path -> path.substring(paths.length())).toList();
            }
        } else {
            try (var files = Files.list(license.getFile().toPath().getParent().resolve(directory))) {
                names = files.map(file -> file.getFileName().toString()).toList();
            }
        }
        for (String filename : names) {
            if (!filename.startsWith(prefix) || !filename.endsWith(".svg")) continue;
            String name = filename.substring(prefix.length(), filename.length() - 4);
            if (!NAME.matcher(name).matches() || name.startsWith("brand-")) continue;
            String key = set + ":" + name;
            found.put(key, new Asset(new Icon(key, label(name), set), new ClassPathResource(paths + filename), SVG));
        }
        if (found.isEmpty()) throw new IOException("No entity icons found in " + paths);
        catalog.putAll(found);
    }

    public List<IconSet> sets() {
        return sets;
    }

    public Icon find(String key) {
        if (key == null || key.isEmpty()) return null;
        Asset asset = builtIn.get(key);
        if (asset != null) return asset.icon();
        if (!key.startsWith("custom:")) return null;
        String filename = key.substring("custom:".length());
        return customFile(filename) == null ? null : customIcon(filename);
    }

    public String selection(String current, String submitted) {
        if (submitted == null || Objects.equals(current, submitted)) return current;
        if (submitted.isEmpty()) return null;
        if (find(submitted) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown icon");
        }
        return submitted;
    }

    public Results search(String set, String query, int page) {
        String[] words = query.toLowerCase(Locale.ROOT).strip().split("[\\s-]+");
        Stream<Icon> icons = builtIn.values().stream().map(Asset::icon);
        if (set.isEmpty() || set.equals("custom")) icons = Stream.concat(icons, customIcons().stream());
        var results = icons.filter(icon -> set.isEmpty() || set.equals(icon.set()))
                .filter(icon -> {
                    String label = icon.label().toLowerCase(Locale.ROOT);
                    return Arrays.stream(words).allMatch(label::contains);
                })
                .skip((long) page * PAGE_SIZE).limit(PAGE_SIZE + 1L).toList();
        return new Results(results.stream().limit(PAGE_SIZE).toList(), results.size() > PAGE_SIZE);
    }

    private List<Icon> customIcons() {
        if (!Files.isDirectory(customDirectory, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (var files = Files.list(customDirectory)) {
            return files.map(path -> path.getFileName().toString())
                    .filter(filename -> customFile(filename) != null)
                    .sorted().map(EntityIcons::customIcon).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path customFile(String filename) {
        if (!CUSTOM_FILE.matcher(filename).matches()) return null;
        Path path = customDirectory.resolve(filename);
        if (!Files.isDirectory(customDirectory, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            long bytes = Files.size(path);
            return bytes > 0 && bytes <= MAX_CUSTOM_BYTES ? path : null;
        } catch (IOException e) {
            return null;
        }
    }

    public Image image(String key) throws IOException {
        Asset asset = builtIn.get(key);
        if (asset != null && asset.resource() != null) return new Image(asset.resource(), asset.type(), false);
        if (!key.startsWith("custom:")) return null;
        String filename = key.substring("custom:".length());
        Path path = customFile(filename);
        if (path == null) return null;
        MediaType type = switch (filename.substring(filename.lastIndexOf('.') + 1)) {
            case "svg" -> SVG;
            case "png" -> MediaType.IMAGE_PNG;
            case "webp" -> MediaType.valueOf("image/webp");
            default -> throw new IllegalStateException("Unexpected icon extension");
        };
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_CUSTOM_BYTES + 1);
            return bytes.length == 0 || bytes.length > MAX_CUSTOM_BYTES
                    ? null : new Image(new ByteArrayResource(bytes), type, true);
        } catch (java.nio.file.NoSuchFileException e) {
            return null;
        }
    }

    private static Icon customIcon(String filename) {
        return new Icon("custom:" + filename, label(filename.substring(0, filename.lastIndexOf('.'))), "custom");
    }

    private static String label(String name) {
        String text = name.replace('-', ' ');
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    public record Icon(String key, String label, String set) {
        public boolean font() {
            return "fa".equals(set);
        }
    }
    public record IconSet(String key, String label) {}
    public record Results(List<Icon> items, boolean hasNext) {}
    public record Image(Resource resource, MediaType type, boolean custom) {}
    private record Asset(Icon icon, Resource resource, MediaType type) {}

    private static Map<String, String> buildCatalog() {
        String keys = """
                apple-whole archive arrow-trend-up award baby bag-shopping basket-shopping
                bed bell bicycle bolt book book-open bookmark box box-archive briefcase broom building
                bullseye burger bus calendar calendar-check camera campground car cart-shopping cat
                chart-column chart-line check check-double circle-check clipboard clock cloud code coffee
                coins compass computer database dog dumbbell envelope feather file file-lines film fire
                fish flag flask folder folder-open football gamepad gift globe graduation-cap
                guitar hammer hand-holding-heart headphones heart heart-pulse house image inbox industry
                key keyboard laptop layer-group leaf lightbulb list list-check location-dot lock map map-pin
                martini-glass microphone mobile-screen moon mountain mug-hot music newspaper note-sticky
                palette paper-plane pen-to-square pencil person-hiking person-running phone pills plane
                plant-wilt plug puzzle-piece recycle ribbon road rocket route seedling server
                shield-halved shoe-prints shop snowflake futbol spoon star suitcase sun tag tags
                thermometer thumbs-up ticket tree trophy truck umbrella user users utensils wallet
                water weight-scale wifi wrench
                """;
        var icons = new TreeMap<String, String>();
        Arrays.stream(keys.strip().split("\\s+")).forEach(key -> icons.put(key, label(key)));
        return icons;
    }
}
