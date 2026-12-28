package com.goodcontent.lineage;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

final class ReflectionBoundaryTest {
    private static final List<String> SOURCE_MARKERS = List.of(
            "java.lang.reflect", "kotlin.reflect", "Class.forName(", ".getMethod(",
            ".getDeclaredMethod(", ".getField(", ".getDeclaredField(", ".getConstructor(",
            ".getDeclaredConstructor(", ".setAccessible(", ".trySetAccessible(",
            "Proxy.newProxyInstance(", "MethodHandles", "VarHandle", "sun.misc.Unsafe",
            "jdk.internal.misc.Unsafe");
    private static final List<String> BINARY_MARKERS = List.of(
            "java/lang/reflect", "kotlin/reflect", "forName", "getMethod", "getDeclaredMethod",
            "getField", "getDeclaredField", "getConstructor", "getDeclaredConstructor",
            "setAccessible", "trySetAccessible", "newProxyInstance", "java/lang/invoke/VarHandle",
            "sun/misc/Unsafe", "jdk/internal/misc/Unsafe");

    @Test void productionSourcesDoNotUseReflection() throws Exception {
        try (var files = Files.walk(Path.of("src"))) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java") || path.toString().endsWith(".kt"))
                    .filter(path -> !path.getFileName().toString().equals("ReflectionBoundaryTest.java"))
                    .toList()) {
                String source = Files.readString(file);
                for (String marker : SOURCE_MARKERS) assertFalse(source.contains(marker), file + ": " + marker);
            }
        }
    }

    @Test void compiledProductionClassesDoNotReferenceReflection() throws Exception {
        Path root = Path.of("build/classes");
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class") && !hasTestSourceSet(root.relativize(path)))
                    .toList()) {
                String bytecode = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1);
                for (String marker : BINARY_MARKERS) assertFalse(hasMarker(bytecode, marker), file + ": " + marker);
            }
        }
    }

    private static boolean hasMarker(String bytecode, String marker) {
        // StackWalker.StackFrame.getMethodName is not Class.getMethod. Match the
        // complete CONSTANT_Utf8 entry so adjacent reflective members remain visible.
        if (marker.equals("getMethod")) bytecode = bytecode.replace("\001\000\015getMethodName", "");
        return bytecode.contains(marker);
    }

    @Test void stackFrameMetadataDoesNotMaskReflectiveLookups() {
        String frame = "\001\000\015getMethodName";
        assertFalse(hasMarker(frame, "getMethod"));
        for (String name : List.of("getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods")) {
            String member = "\001\000" + (char) name.length() + name;
            org.junit.jupiter.api.Assertions.assertTrue(hasMarker(frame + member, name.startsWith("getDeclared")
                    ? "getDeclaredMethod" : "getMethod"));
        }
    }

    @Test void classExclusionUsesSourceSetPathComponents() {
        org.junit.jupiter.api.Assertions.assertTrue(hasTestSourceSet(Path.of("java", "test", "com", "ReflectionBoundaryTest.class")));
        org.junit.jupiter.api.Assertions.assertTrue(hasTestSourceSet(Path.of("kotlin", "test", "Example.class")));
        assertFalse(hasTestSourceSet(Path.of("java", "main", "com", "test", "Production.class")));
    }

    private static boolean hasTestSourceSet(Path relative) {
        return relative.getNameCount() >= 3 && relative.getName(1).toString().equals("test");
    }
}
