package com.ghostlock.plugin.api.v2;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class ApiDumpGenerator {
    private static final String PACKAGE_PATH = "com/ghostlock/plugin/api/v2";
    private static final String PACKAGE_NAME = "com.ghostlock.plugin.api.v2";
    private static final java.util.regex.Pattern TOP_LEVEL_CLASS_NAME =
            java.util.regex.Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    private ApiDumpGenerator() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("expected classes directory and output path");
        List<Path> packageDirectories = Arrays.stream(args[0].split(java.util.regex.Pattern.quote(File.pathSeparator)))
                .map(Path::of)
                .map(path -> path.resolve(PACKAGE_PATH))
                .filter(Files::isDirectory)
                .toList();
        List<Class<?>> types = new ArrayList<>();
        List<String> simpleNames = new ArrayList<>();
        for (Path packageDirectory : packageDirectories) {
            try (Stream<Path> files = Files.list(packageDirectory)) {
                simpleNames.addAll(files.filter(path -> path.getFileName().toString().endsWith(".class"))
                        .filter(path -> !path.getFileName().toString().contains("$"))
                        .map(path -> path.getFileName().toString().replaceFirst("\\.class$", ""))
                        .filter(name -> TOP_LEVEL_CLASS_NAME.matcher(name).matches())
                        .filter(name -> !name.endsWith("Kt"))
                        .toList());
            }
        }
        for (String simpleName : simpleNames.stream().distinct().sorted().toList()) {
            Class<?> type = Class.forName(PACKAGE_NAME + "." + simpleName);
            if (Modifier.isPublic(type.getModifiers())) types.add(type);
        }
        StringBuilder dump = new StringBuilder("# GhostLock plugin API v2 public ABI\n");
        for (Class<?> type : types) dumpType(dump, type);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.getParent());
        Files.writeString(output, dump.toString(), StandardCharsets.UTF_8);
    }

    private static void dumpType(StringBuilder dump, Class<?> type) throws IllegalAccessException {
        dump.append("\nTYPE ").append(type.getName()).append(' ')
                .append(kind(type)).append(' ').append(modifiers(type.getModifiers())).append('\n');
        if (type.getSuperclass() != null && type.getSuperclass() != Object.class
                && !type.isEnum() && !type.isRecord()) {
            dump.append("  EXTENDS ").append(name(type.getGenericSuperclass())).append('\n');
        }
        List<String> interfaces = Arrays.stream(type.getGenericInterfaces())
                .map(ApiDumpGenerator::name).sorted().toList();
        if (!interfaces.isEmpty()) dump.append("  IMPLEMENTS ").append(String.join(",", interfaces)).append('\n');
        if (type.isEnum()) {
            dump.append("  ENUM_CONSTANTS ").append(Arrays.stream(type.getEnumConstants())
                    .map(Object::toString).collect(Collectors.joining(","))).append('\n');
        }
        if (type.isSealed()) {
            dump.append("  PERMITS ").append(Arrays.stream(type.getPermittedSubclasses())
                    .map(ApiDumpGenerator::name).sorted().collect(Collectors.joining(","))).append('\n');
        }
        if (type.isRecord()) {
            dump.append("  RECORD_COMPONENTS ").append(Arrays.stream(type.getRecordComponents())
                    .map(component -> name(component.getGenericType()) + " " + component.getName())
                    .collect(Collectors.joining(","))).append('\n');
        }
        for (Field field : Arrays.stream(type.getDeclaredFields())
                .filter(ApiDumpGenerator::publicOrProtected)
                .sorted(Comparator.comparing(Field::getName)).toList()) {
            dump.append("  FIELD ").append(modifiers(field.getModifiers())).append(' ')
                    .append(name(field.getGenericType())).append(' ').append(field.getName());
            if (Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers())
                    && (field.getType().isPrimitive() || field.getType() == String.class)) {
                dump.append('=').append(field.get(null));
            }
            dump.append('\n');
        }
        for (Constructor<?> constructor : Arrays.stream(type.getDeclaredConstructors())
                .filter(ApiDumpGenerator::publicOrProtected)
                .sorted(Comparator.comparing(ApiDumpGenerator::constructorKey)).toList()) {
            dump.append("  CTOR ").append(modifiers(constructor.getModifiers())).append(' ')
                    .append(type.getSimpleName()).append('(')
                    .append(parameters(constructor.getGenericParameterTypes()))
                    .append(')').append(exceptions(constructor.getGenericExceptionTypes())).append('\n');
        }
        for (Method method : Arrays.stream(type.getDeclaredMethods())
                .filter(ApiDumpGenerator::publicOrProtected)
                .filter(method -> !method.isSynthetic() && !method.isBridge())
                .sorted(Comparator.comparing(ApiDumpGenerator::methodKey)).toList()) {
            dump.append("  METHOD ").append(modifiers(method.getModifiers())).append(' ')
                    .append(name(method.getGenericReturnType())).append(' ').append(method.getName())
                    .append('(').append(parameters(method.getGenericParameterTypes())).append(')')
                    .append(exceptions(method.getGenericExceptionTypes())).append('\n');
        }
        KotlinApiSurfaceDump.append(dump, type);
        for (Class<?> nested : Arrays.stream(type.getDeclaredClasses())
                .filter(member -> Modifier.isPublic(member.getModifiers()))
                .filter(member -> !member.isSynthetic())
                .sorted(Comparator.comparing(Class::getName)).toList()) {
            dumpType(dump, nested);
        }
    }

    private static String kind(Class<?> type) {
        if (type.isAnnotation()) return "annotation";
        if (type.isEnum()) return "enum";
        if (type.isRecord()) return "record";
        if (type.isInterface()) return "interface";
        return "class";
    }

    private static String modifiers(int value) {
        return Modifier.toString(value & (Modifier.PUBLIC | Modifier.PROTECTED | Modifier.ABSTRACT
                | Modifier.STATIC | Modifier.FINAL));
    }

    private static boolean publicOrProtected(Field field) {
        return publicOrProtected(field.getModifiers());
    }

    private static boolean publicOrProtected(Constructor<?> constructor) {
        return publicOrProtected(constructor.getModifiers());
    }

    private static boolean publicOrProtected(Method method) {
        return publicOrProtected(method.getModifiers());
    }

    private static boolean publicOrProtected(int value) {
        return Modifier.isPublic(value) || Modifier.isProtected(value);
    }

    private static String constructorKey(Constructor<?> value) {
        return parameters(value.getParameterTypes());
    }

    private static String methodKey(Method value) {
        return value.getName() + "(" + parameters(value.getParameterTypes()) + "):" + name(value.getReturnType());
    }

    private static String parameters(Type[] types) {
        return Arrays.stream(types).map(ApiDumpGenerator::name).collect(Collectors.joining(","));
    }

    private static String exceptions(Type[] types) {
        return types.length == 0 ? "" : " throws "
                + Arrays.stream(types).map(ApiDumpGenerator::name).sorted().collect(Collectors.joining(","));
    }

    private static String name(Type type) {
        return type.getTypeName();
    }
}
