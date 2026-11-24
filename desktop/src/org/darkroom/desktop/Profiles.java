/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import org.darkroom.FilmStock;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Profiles {
    static List<FilmStock> load(Path custom) throws IOException {
        Map<String, FilmStock> result = new LinkedHashMap<>();
        try (InputStream index = Profiles.class.getResourceAsStream("/films/index.txt")) {
            if (index == null) throw new IOException("Built-in film index is missing");
            try (java.util.Scanner scanner = new java.util.Scanner(index, "UTF-8")) {
                while (scanner.hasNextLine()) {
                    String name = scanner.nextLine().trim();
                    if (name.isEmpty()) continue;
                    try (InputStream in = Profiles.class.getResourceAsStream("/films/" + name)) {
                        if (in == null) throw new IOException("Built-in profile missing: " + name);
                        put(result, name, in, true);
                    }
                }
            }
        }
        if (custom != null) {
            try (java.nio.file.DirectoryStream<Path> files = Files.newDirectoryStream(custom, "*.film")) {
                for (Path file : files) {
                    try (InputStream in = Files.newInputStream(file)) {
                        put(result, file.getFileName().toString(), in, false);
                    } catch (IllegalArgumentException ex) {
                        throw new IOException("Invalid profile " + file + ": " + ex.getMessage(), ex);
                    }
                }
            }
        }
        if (result.isEmpty()) throw new IOException("No film profiles found");
        List<FilmStock> films = new ArrayList<>(result.values());
        Collections.sort(films, Comparator.comparing((FilmStock f) -> f.name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(f -> f.name).thenComparing(f -> f.id));
        return films;
    }

    private static void put(Map<String, FilmStock> result, String name, InputStream in, boolean builtIn) throws IOException {
        FilmStock stock = FilmStock.read(name, in, builtIn);
        result.put(stock.id, stock);
    }
}
