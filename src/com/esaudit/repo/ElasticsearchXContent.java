package com.esaudit.repo;

import org.elasticsearch.common.bytes.BytesArray;
import org.elasticsearch.common.xcontent.XContentHelper;
import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;
import org.elasticsearch.repositories.RepositoryData;
import org.elasticsearch.snapshots.SnapshotInfo;

import java.io.Closeable;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reflection bridge to the Elasticsearch metadata parsers, which changed packages and signatures
 * between 7.0 and 7.17. Shard manifests ({@code indices/<id>/<shard>/snap-<uuid>.dat}) and root
 * snapshot metadata ({@code snap-<uuid>.dat}) share the same {@code ChecksumBlobStoreFormat}
 * codec, so both are read through {@link #readChecksumFormat}.
 */
final class ElasticsearchXContent {

    private ElasticsearchXContent() {
    }

    /** Parses a value from the deserialized XContent parser of the legacy format constructor. */
    private interface ParserReader {
        Object read(Object parser) throws IOException;
    }

    static Closeable parser(BytesArray bytes) throws IOException {
        Object registry = staticField(namedXContentRegistryClass(), "EMPTY");
        Class<?> handlerClass = classForVersionedPackage("DeprecationHandler");
        Object handler = staticField(handlerClass, "THROW_UNSUPPORTED_OPERATION");

        for (Method method : XContentHelper.class.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getName().equals("createParser")
                    && Modifier.isStatic(method.getModifiers())
                    && parameters.length == 3
                    && parameters[0].isInstance(registry)
                    && parameters[1].isInstance(handler)
                    && parameters[2].isInstance(bytes)) {
                return (Closeable) invoke(method, null, registry, handler, bytes);
            }
        }
        throw new IOException("No compatible XContentHelper.createParser API was found.");
    }

    static RepositoryData repositoryData(Closeable parser, long generation) throws IOException {
        for (Method method : RepositoryData.class.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!method.getName().equals("snapshotsFromXContent")
                    || !Modifier.isStatic(method.getModifiers())
                    || parameters.length < 2
                    || !parameters[0].isInstance(parser)
                    || !isLong(parameters[1])) {
                continue;
            }
            if (parameters.length == 2) {
                return (RepositoryData) invoke(method, null, parser, generation);
            }
            if (parameters.length == 3 && isBoolean(parameters[2])) {
                return (RepositoryData) invoke(method, null, parser, generation, false);
            }
        }
        throw new IOException("No compatible RepositoryData.snapshotsFromXContent API was found.");
    }

    /** Reads a shard manifest ({@code indices/<id>/<shard>/snap-<uuid>.dat}). */
    static BlobStoreIndexShardSnapshot shardSnapshot(Path file) throws IOException {
        return (BlobStoreIndexShardSnapshot) readChecksumFormat(file, "INDEX_SHARD_SNAPSHOT_FORMAT",
                BlobStoreIndexShardSnapshot.class, "fromXContent");
    }

    /** Reads root snapshot metadata ({@code snap-<uuid>.dat}), including per-shard failures. */
    static SnapshotInfo snapshotInfo(Path file) throws IOException {
        return (SnapshotInfo) readChecksumFormat(file, "SNAPSHOT_FORMAT", SnapshotInfo.class, "fromXContentInternal");
    }

    /**
     * Reads a {@code ChecksumBlobStoreFormat} blob. Elasticsearch 7.6+ exposes the formats as public
     * static fields of {@code BlobStoreRepository} with a stateless {@code deserialize} method; older
     * versions require constructing the format with a reader function and a {@code BlobContainer}.
     */
    private static Object readChecksumFormat(Path file, String formatFieldName, Class<?> resultClass,
                                             String parserMethodName) throws IOException {
        Object registry = staticField(namedXContentRegistryClass(), "EMPTY");
        Class<?> formatClass;
        Object format;
        try {
            formatClass = Class.forName("org.elasticsearch.repositories.blobstore.ChecksumBlobStoreFormat");
            try {
                Field field = Class.forName("org.elasticsearch.repositories.blobstore.BlobStoreRepository")
                        .getField(formatFieldName);
                format = field.get(null);
            } catch (NoSuchFieldException e) {
                format = null;
            }
        } catch (ReflectiveOperationException e) {
            throw new IOException("Elasticsearch snapshot metadata format was not found.", e);
        }

        if (format == null) {
            return readWithLegacyFormat(formatClass, registry, file,
                    parser -> parseWithStaticMethod(resultClass, parserMethodName, parser));
        }

        for (Method method : formatClass.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getName().equals("deserialize")
                    && parameters.length == 3
                    && parameters[0] == String.class
                    && parameters[1].isInstance(registry)) {
                if (InputStream.class.isAssignableFrom(parameters[2])) {
                    try (InputStream input = Files.newInputStream(file)) {
                        return invoke(method, format, "snap", registry, input);
                    }
                }
                BytesArray bytes = new BytesArray(Files.readAllBytes(file));
                if (parameters[2].isInstance(bytes)) {
                    return invoke(method, format, "snap", registry, bytes);
                }
            }
        }
        throw new IOException("No compatible API was found to read the snapshot metadata format.");
    }

    private static Object readWithLegacyFormat(Class<?> formatClass, Object registry, Path file,
                                               ParserReader reader) throws IOException {
        Class<?> blobContainerClass;
        try {
            blobContainerClass = Class.forName("org.elasticsearch.common.blobstore.BlobContainer");
        } catch (ClassNotFoundException e) {
            throw new IOException("Elasticsearch BlobContainer was not found.", e);
        }

        Object format = createLegacyFormat(formatClass, registry, reader);
        Object blobContainer = Proxy.newProxyInstance(
                blobContainerClass.getClassLoader(),
                new Class<?>[]{blobContainerClass},
                (proxy, method, args) -> {
                    if (method.getName().equals("readBlob") && args.length == 1) {
                        return new FileInputStream(file.toFile());
                    }
                    if (method.getDeclaringClass() == Object.class) {
                        if (method.getName().equals("toString")) {
                            return "read-only snapshot metadata source";
                        }
                        if (method.getName().equals("hashCode")) {
                            return System.identityHashCode(proxy);
                        }
                        if (method.getName().equals("equals")) {
                            return proxy == args[0];
                        }
                    }
                    throw new UnsupportedOperationException("BlobContainer." + method.getName());
                });

        for (Method method : formatClass.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getName().equals("readBlob")
                    && parameters.length == 2
                    && parameters[0].isInstance(blobContainer)
                    && parameters[1] == String.class) {
                return invoke(method, format, blobContainer, file.getFileName().toString());
            }
        }
        throw new IOException("No compatible API was found to read the snapshot metadata format.");
    }

    private static Object createLegacyFormat(Class<?> formatClass, Object registry, ParserReader reader)
            throws IOException {
        for (Constructor<?> constructor : formatClass.getConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if ((parameters.length != 5 && parameters.length != 6)
                    || parameters[0] != String.class
                    || parameters[1] != String.class
                    || !parameters[2].isInterface()
                    || !parameters[3].isInstance(registry)
                    || !isBoolean(parameters[4])) {
                continue;
            }

            Object readerProxy = Proxy.newProxyInstance(
                    parameters[2].getClassLoader(),
                    new Class<?>[]{parameters[2]},
                    (proxy, method, args) -> {
                        if (method.getName().equals("apply") && args.length == 1) {
                            return reader.read(args[0]);
                        }
                        if (method.getDeclaringClass() == Object.class) {
                            if (method.getName().equals("toString")) {
                                return "snapshot metadata parser";
                            }
                            if (method.getName().equals("hashCode")) {
                                return System.identityHashCode(proxy);
                            }
                            if (method.getName().equals("equals")) {
                                return proxy == args[0];
                            }
                        }
                        throw new UnsupportedOperationException("XContent reader." + method.getName());
                    });

            Object[] args;
            if (parameters.length == 5) {
                args = new Object[]{"snapshot", "snap-%s.dat", readerProxy, registry, false};
            } else {
                args = new Object[]{
                        "snapshot",
                        "snap-%s.dat",
                        readerProxy,
                        registry,
                        false,
                        staticField(parameters[5], "SMILE")
                };
            }
            try {
                return constructor.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new IOException("Unable to initialize the snapshot metadata reader.", e);
            }
        }
        throw new IOException("No compatible constructor was found for the snapshot metadata format.");
    }

    /** Invokes {@code resultClass.methodName(parser)} or {@code resultClass.methodName(String, parser)}. */
    private static Object parseWithStaticMethod(Class<?> resultClass, String methodName, Object parser)
            throws IOException {
        for (Method method : resultClass.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!method.getName().equals(methodName) || !Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (parameters.length == 1 && parameters[0].isInstance(parser)) {
                return invoke(method, null, parser);
            }
            if (parameters.length == 2 && parameters[0] == String.class && parameters[1].isInstance(parser)) {
                return invoke(method, null, "snapshot", parser);
            }
        }
        throw new IOException("No compatible " + resultClass.getSimpleName() + "." + methodName + " API was found.");
    }

    private static Class<?> namedXContentRegistryClass() throws IOException {
        return classForVersionedPackage("NamedXContentRegistry");
    }

    private static Class<?> classForVersionedPackage(String simpleName) throws IOException {
        String[] names = {
                "org.elasticsearch.xcontent." + simpleName,
                "org.elasticsearch.common.xcontent." + simpleName
        };
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException ignored) {
                // Try the package used by the other Elasticsearch version family.
            }
        }
        throw new IOException("XContent class was not found: " + simpleName);
    }

    private static Object staticField(Class<?> type, String name) throws IOException {
        try {
            return type.getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IOException("XContent field was not found: " + type.getName() + "." + name, e);
        }
    }

    private static Object invoke(Method method, Object target, Object... args) throws IOException {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            throw new IOException("Failed to invoke Elasticsearch API: " + method, e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            throw new IOException("Elasticsearch API failed: " + method, cause);
        }
    }

    private static boolean isLong(Class<?> type) {
        return type == long.class || type == Long.class;
    }

    private static boolean isBoolean(Class<?> type) {
        return type == boolean.class || type == Boolean.class;
    }
}
