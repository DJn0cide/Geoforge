package com.geoforge.core;

import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** HotSpot never compiles a method of more than 8000 bytes of bytecode; ColumnSampler.column once ran in the interpreter for that reason. */
class HugeMethodTest {
    @Test
    void everyMethodCanBeCompiled() throws Exception {
        Path root = Path.of(com.geoforge.core.model.ColumnSampler.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> args = new ArrayList<>(List.of("-c", "-p"));
        try (var files = Files.walk(root)) { files.filter(f -> f.toString().endsWith(".class")).forEach(f -> args.add(f.toString())); }
        assertTrue(args.size() > 10, "no classes found in " + root);
        StringWriter out = new StringWriter();
        ToolProvider.findFirst("javap").orElseThrow().run(new PrintWriter(out), new PrintWriter(new StringWriter()), args.toArray(String[]::new));
        String method = "";
        List<String> huge = new ArrayList<>();
        for (String l : out.toString().split("\\R")) {
            if (l.startsWith("  ") && !l.startsWith("   ")) method = l.trim();
            int colon = l.indexOf(": ");
            if (l.startsWith("    ") && colon > 0 && l.substring(0, colon).trim().matches("\\d+") && Integer.parseInt(l.substring(0, colon).trim()) >= 7900
                    && !huge.contains(method)) huge.add(method);
        }
        assertTrue(huge.isEmpty(), "too large to be compiled, split them: " + huge);
    }
}
