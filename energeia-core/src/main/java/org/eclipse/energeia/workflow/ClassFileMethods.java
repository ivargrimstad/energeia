/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.workflow;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads two facts about a class's methods that reflection cannot give:
 * <ul>
 *   <li>the order the methods are declared in the source, which {@code javac} preserves in the
 *       class file while {@link Class#getDeclaredMethods()} makes no promise, and</li>
 *   <li>which annotation elements were written explicitly, so that {@code @Action(order = 0)} can
 *       be told apart from {@code @Action}. The class file records only explicit values.</li>
 * </ul>
 * When the class file cannot be read, callers fall back to reflection.
 */
final class ClassFileMethods {

    private final Map<String, Integer> declarationIndex = new HashMap<>();
    private final Map<String, Map<String, Set<String>>> explicitElements = new HashMap<>();

    private ClassFileMethods() {}

    /**
     * @return the parsed methods, or {@code null} if the class file is unavailable or unreadable
     */
    static ClassFileMethods of(Class<?> type) {
        ClassLoader loader = type.getClassLoader();
        String resource = type.getName().replace('.', '/') + ".class";
        try (InputStream in = loader == null
                ? ClassLoader.getSystemResourceAsStream(resource)
                : loader.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            ClassFileMethods methods = new ClassFileMethods();
            methods.parse(new DataInputStream(new ByteArrayInputStream(in.readAllBytes())));
            return methods;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * @return the position of the method among its class's declared methods, or
     *         {@link Integer#MAX_VALUE} if it is unknown
     */
    int declarationIndex(Method method) {
        return declarationIndex.getOrDefault(key(method), Integer.MAX_VALUE);
    }

    /**
     * @return whether {@code element} of the annotation on the method was written explicitly
     */
    boolean isExplicit(Method method, Class<? extends Annotation> annotation, String element) {
        Map<String, Set<String>> byAnnotation = explicitElements.get(key(method));
        if (byAnnotation == null) {
            return false;
        }
        Set<String> elements = byAnnotation.get(descriptor(annotation));
        return elements != null && elements.contains(element);
    }

    private static String key(Method method) {
        StringBuilder sb = new StringBuilder(method.getName()).append('(');
        for (Class<?> p : method.getParameterTypes()) {
            sb.append(descriptor(p));
        }
        return sb.append(')').append(descriptor(method.getReturnType())).toString();
    }

    static String descriptor(Class<?> type) {
        if (type.isArray()) {
            return type.getName().replace('.', '/');
        }
        if (type.isPrimitive()) {
            if (type == void.class) return "V";
            if (type == boolean.class) return "Z";
            if (type == byte.class) return "B";
            if (type == char.class) return "C";
            if (type == short.class) return "S";
            if (type == int.class) return "I";
            if (type == long.class) return "J";
            if (type == float.class) return "F";
            return "D";
        }
        return "L" + type.getName().replace('.', '/') + ";";
    }

    private void parse(DataInputStream in) throws IOException {
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("Not a class file");
        }
        in.readUnsignedShort(); // minor
        in.readUnsignedShort(); // major
        String[] utf8 = readConstantPool(in);
        in.readUnsignedShort(); // access flags
        in.readUnsignedShort(); // this class
        in.readUnsignedShort(); // super class
        int interfaces = in.readUnsignedShort();
        in.skipNBytes(2L * interfaces);

        int fields = in.readUnsignedShort();
        for (int i = 0; i < fields; i++) {
            in.skipNBytes(6);
            skipAttributes(in);
        }

        int methods = in.readUnsignedShort();
        for (int i = 0; i < methods; i++) {
            in.readUnsignedShort(); // access flags
            String name = utf8[in.readUnsignedShort()];
            String descriptor = utf8[in.readUnsignedShort()];
            String key = name + descriptor;
            declarationIndex.putIfAbsent(key, i);
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                String attribute = utf8[in.readUnsignedShort()];
                int length = in.readInt();
                if ("RuntimeVisibleAnnotations".equals(attribute)) {
                    explicitElements.put(key, readAnnotations(in, utf8));
                } else {
                    in.skipNBytes(length);
                }
            }
        }
    }

    private static String[] readConstantPool(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        String[] utf8 = new String[count];
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> utf8[i] = in.readUTF();
                case 3, 4 -> in.skipNBytes(4); // Integer, Float
                case 5, 6 -> { // Long, Double take two slots
                    in.skipNBytes(8);
                    i++;
                }
                case 7, 8, 16, 19, 20 -> in.skipNBytes(2); // Class, String, MethodType, Module, Package
                case 9, 10, 11, 12, 17, 18 -> in.skipNBytes(4); // refs, NameAndType, (Invoke)Dynamic
                case 15 -> in.skipNBytes(3); // MethodHandle
                default -> throw new IOException("Unknown constant pool tag " + tag);
            }
        }
        return utf8;
    }

    private static void skipAttributes(DataInputStream in) throws IOException {
        int attributes = in.readUnsignedShort();
        for (int a = 0; a < attributes; a++) {
            in.readUnsignedShort();
            in.skipNBytes(in.readInt());
        }
    }

    private static Map<String, Set<String>> readAnnotations(DataInputStream in, String[] utf8) throws IOException {
        Map<String, Set<String>> result = new HashMap<>();
        int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            String type = utf8[in.readUnsignedShort()];
            result.put(type, readAnnotationBody(in, utf8));
        }
        return result;
    }

    private static Set<String> readAnnotationBody(DataInputStream in, String[] utf8) throws IOException {
        Set<String> elements = new HashSet<>();
        int pairs = in.readUnsignedShort();
        for (int p = 0; p < pairs; p++) {
            elements.add(utf8[in.readUnsignedShort()]);
            skipElementValue(in, utf8);
        }
        return elements;
    }

    private static void skipElementValue(DataInputStream in, String[] utf8) throws IOException {
        int tag = in.readUnsignedByte();
        switch (tag) {
            case 'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z', 's', 'c' -> in.skipNBytes(2);
            case 'e' -> in.skipNBytes(4);
            case '@' -> {
                in.readUnsignedShort();
                readAnnotationBody(in, utf8);
            }
            case '[' -> {
                int values = in.readUnsignedShort();
                for (int v = 0; v < values; v++) {
                    skipElementValue(in, utf8);
                }
            }
            default -> throw new IOException("Unknown element value tag " + (char) tag);
        }
    }

    /** For tests: the method keys in declaration order. */
    List<String> keysInOrder() {
        List<String> keys = new ArrayList<>(declarationIndex.keySet());
        keys.sort((a, b) -> Integer.compare(declarationIndex.get(a), declarationIndex.get(b)));
        return keys;
    }
}
