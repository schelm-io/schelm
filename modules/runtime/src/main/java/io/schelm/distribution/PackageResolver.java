// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;

/** Retrieve two finished products. Private dependency resolution belongs to producer builds. */
public final class PackageResolver {
    private PackageResolver() {}
    public record Selection(String id, String version, String location) {
        public Selection {
            if (id == null || id.isBlank() || version == null || version.isBlank() || location == null || location.isBlank())
                throw new IllegalArgumentException("Package id, version and location must not be blank");
        }
    }
    public record Resolved(PreparedProduct application, PreparedProduct operator) {}
    private record Product(String digest, ProductArchive.Preparation preparation) {
        PreparedProduct prepared() { return preparation.product(); }
        ProductDescriptor descriptor() { return prepared().descriptor(); }
    }

    /** Create a missing lock, or verify its pins and recheck selected local sources without refreshing it. */
    public static Resolved resolve(Path checkout, String repository, Selection application, Selection operator) {
        return resolve(checkout, repository, application, operator, null);
    }
    public static Resolved resolve(Path checkout, String repository, Selection application, Selection operator, RepositoryAuthentication authentication) {
        return resolve(checkout, checkout.resolve("schelm.lock"), repository, application, repository, operator, "default", authentication);
    }
    public static Resolved resolve(Path checkout, Path lock, String applicationRepository, Selection application,
                                   String operatorRepository, Selection operator, String operatorProfile, RepositoryAuthentication authentication) {
        return execute(checkout, lock, applicationRepository, application, operatorRepository, operator, operatorProfile,
                true, true, Duration.ofSeconds(60), authentication);
    }
    public static Resolved locked(Path checkout, String repository, Selection application, Selection operator) {
        return locked(checkout, repository, application, operator, Duration.ofSeconds(60));
    }
    static Resolved locked(Path checkout, String repository, Selection application, Selection operator, Duration deadline) {
        return execute(checkout, checkout.resolve("schelm.lock"), repository, application, repository, operator, "default",
                false, true, deadline, null);
    }
    /** Verify a reviewed selection using local archives only; never retrieve or create a lock. */
    public static Resolved cached(Path checkout, String repository, Selection application, Selection operator) {
        return cached(checkout, checkout.resolve("schelm.lock"), repository, application, repository, operator, "default");
    }
    public static Resolved cached(Path checkout, Path lock, String applicationRepository, Selection application,
                                  String operatorRepository, Selection operator, String operatorProfile) {
        return execute(checkout, lock, applicationRepository, application, operatorRepository, operator, operatorProfile,
                false, false, Duration.ofSeconds(60), null);
    }
    /** Replay the Operator pin of a matching deployment lock without opening the Application archive. */
    public static PreparedProduct cachedOperator(Path checkout, Path lock, Selection application,
                                                 String operatorRepository, Selection operator, String operatorProfile) {
        try {
            Path root = checkout.toAbsolutePath().normalize();
            Path lockFile = lockPath(root, lock);
            if (!Files.exists(lockFile)) throw missingLock(lockFile);
            var pins = readLock(lockFile, application, operator, operatorProfile);
            var location = source(root, operatorRepository, operator, false);
            var product = materialize(root, location, operator, "operator", pins.get("operator.sha256"), false,
                    new ProductArchive.Budget(), false, Duration.ZERO, null);
            selected(product, operator, "operator");
            validateClasses(List.of(product));
            return product.prepared();
        } catch (IOException failure) {
            throw new PackageVerificationException("Operator Package verification failed; inspect the local cache", failure);
        }
    }

    /** Resolve one finished Operator, creating its pin only after successful admission. */
    public static PreparedProduct resolveOperator(Path checkout, Path lock, String repository, Selection operator,
                                                  String context, String stage, String profile,
                                                  RepositoryAuthentication authentication) {
        return operator(checkout, lock, repository, operator, context, stage, profile, true, authentication);
    }

    /** Replay one owned Operator pin from the local cache without retrieving or writing a pin. */
    public static PreparedProduct cachedOperator(Path checkout, Path lock, String repository, Selection operator,
                                                 String context, String stage, String profile) {
        return operator(checkout, lock, repository, operator, context, stage, profile, false, null);
    }

    private static PreparedProduct operator(Path checkout, Path lock, String repository, Selection selection,
                                             String context, String stage, String profile, boolean resolve,
                                             RepositoryAuthentication authentication) {
        Path root = checkout.toAbsolutePath().normalize();
        Path pin = lock.toAbsolutePath().normalize();
        try {
            checkOperatorPinPath(root, pin, false);
            var headers = Map.of("format", ProductDescriptor.FORMAT, "runtime", ProductDescriptor.RUNTIME,
                    "lockFormat", "1", "scope", "operator", "target", context, "stage", stage,
                    "operator.profile", profile, "operator.id", selection.id(), "operator.version", selection.version());
            boolean pinned = Files.exists(pin, LinkOption.NOFOLLOW_LINKS);
            if (!pinned && !resolve)
                throw new PackageVerificationException("Missing Operator lock " + safe(pin.toString()) + "; run schelm resolve --operations " + context);
            String digest = pinned ? operatorDigest(pin, headers) : null;
            URI source;
            try {
                source = source(root, repository, selection, authentication != null);
                if (authentication != null) authentication.requireSelected(source);
            } catch (CredentialFailure failure) { throw failure; }
            catch (RuntimeException failure) {
                if (authentication != null) throw new CredentialFailure(CredentialFailure.Kind.CONFIGURATION, failure);
                throw failure;
            }
            var product = materialize(root, source, selection, "operator", digest, resolve,
                    new ProductArchive.Budget(), resolve, Duration.ofSeconds(60), authentication);
            selected(product, selection, "operator");
            validateClasses(List.of(product));
            if (!pinned) {
                checkOperatorPinPath(root, pin, true);
                var entries = new TreeMap<>(headers);
                entries.put("operator.sha256", product.digest());
                publishLock(pin, entries, "Schelm finished Operator lock; review and commit with schelm-repo.yaml.");
            }
            return product.prepared();
        } catch (IOException failure) {
            throw new PackageVerificationException("Cannot verify or write Operator lock " + safe(pin.toString()), failure);
        }
    }

    private static String operatorDigest(Path path, Map<String, String> headers) throws IOException {
        Properties properties;
        try (InputStream stream = Files.newInputStream(path)) {
            properties = readProperties(stream, "Operator lock");
        } catch (IllegalArgumentException failure) {
            throw new PackageVerificationException("Malformed Operator lock " + safe(path.toString()), failure);
        }
        var expected = new HashSet<>(headers.keySet());
        expected.add("operator.sha256");
        if (!properties.stringPropertyNames().equals(expected))
            throw new PackageVerificationException("Invalid fields in Operator lock " + safe(path.toString()));
        for (var entry : new TreeMap<>(headers).entrySet())
            if (!entry.getValue().equals(properties.getProperty(entry.getKey())))
                throw new PackageVerificationException("Operator lock " + safe(path.toString()) + " differs from the selection at " + entry.getKey());
        String digest = properties.getProperty("operator.sha256");
        if (!digest.matches("[0-9a-f]{64}"))
            throw new PackageVerificationException("Invalid SHA-256 pin in Operator lock " + safe(path.toString()));
        return digest;
    }

    private static void checkOperatorPinPath(Path root, Path pin, boolean createParents) throws IOException {
        if (!pin.startsWith(root) || pin.equals(root))
            throw new IllegalArgumentException("Operator lock must be inside the checkout");
        Path current = root;
        for (Path directory : root.relativize(pin.getParent())) {
            current = current.resolve(directory);
            if (createParents && Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) {
                try { Files.createDirectory(current); }
                catch (FileAlreadyExistsException concurrentCreation) {
                    // Both writers still verify the directory and contend for the same create-only lock.
                }
            }
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)
                    && (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)
                        || Files.exists(current.resolve(".git"), LinkOption.NOFOLLOW_LINKS)))
                throw new PackageVerificationException("Operator lock directory must be an ordinary checkout directory: " + safe(current.toString()));
        }
        if (Files.exists(pin, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(pin, LinkOption.NOFOLLOW_LINKS))
            throw new PackageVerificationException("Operator lock must be a regular file: " + safe(pin.toString()));
    }

    private static Path lockPath(Path root, Path lock) throws IOException {
        Path path = lock.toAbsolutePath().normalize();
        if (!path.startsWith(root) || !path.getParent().toRealPath().startsWith(root.toRealPath()))
            throw new IllegalArgumentException("Deployment lock must be inside the checkout");
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Deployment lock must be a regular file: " + path);
        return path;
    }

    private static PackageVerificationException missingLock(Path lock) {
        return new PackageVerificationException("Missing " + safe(lock.getFileName().toString()) + "; run resolve and review the lock");
    }

    private static Resolved execute(Path checkout, Path lock, String applicationRepository, Selection application,
                                    String operatorRepository, Selection operator, String operatorProfile, boolean create, boolean retrieve,
                                    Duration deadline, RepositoryAuthentication authentication) {
        try {
            Path root = checkout.toAbsolutePath().normalize(), lockFile = lockPath(root, lock);
            URI appSource, opsSource;
            try {
                appSource = source(root, applicationRepository, application, authentication != null);
                opsSource = source(root, operatorRepository, operator, authentication != null);
                if (authentication != null) authentication.requireSelected(appSource, opsSource);
            } catch (CredentialFailure failure) { throw failure; }
            catch (RuntimeException failure) {
                if (authentication != null) throw new CredentialFailure(CredentialFailure.Kind.CONFIGURATION, failure);
                throw failure;
            }
            Map<String, String> pins = Files.exists(lockFile) ? readLock(lockFile, application, operator, operatorProfile) : null;
            if (pins == null && !create) throw missingLock(lockFile);
            ProductArchive.Budget budget = new ProductArchive.Budget();
            Product app = materialize(root, appSource, application, "application", pins == null ? null : pins.get("application.sha256"), create, budget, retrieve, deadline, authentication);
            Product ops = materialize(root, opsSource, operator, "operator", pins == null ? null : pins.get("operator.sha256"), create, budget, retrieve, deadline, authentication);
            selected(app, application, "application"); selected(ops, operator, "operator");
            admittedContractTypes(app.prepared(), ops.prepared());
            validateClasses(List.of(app, ops));
            validateDistinctMembers(app.prepared(), ops.prepared());
            if (pins == null) writeLock(lockFile, application, operator, operatorProfile, app.digest(), ops.digest());
            return new Resolved(app.prepared(), ops.prepared());
        } catch (IOException failure) {
            throw new PackageVerificationException("Package resolution failed; inspect selected sources and local cache", failure);
        }
    }

    /** Returns the exact contract anchors whose compile-time artifact matches the selected original. */
    public static Set<String> admittedContractTypes(PreparedProduct application, PreparedProduct operator) {
        Set<String> types = new LinkedHashSet<>();
        for (var entry : application.descriptor().requiresContracts().entrySet()) {
            String id = entry.getKey();
            var required = entry.getValue();
            var offered = operator.descriptor().providesContracts().get(id);
            String selection = "Application " + safe(application.descriptor().id()) + ":" + safe(application.descriptor().version())
                    + " requires contract " + id + " artifact " + required.getArtifact() + "; selected Operator "
                    + safe(operator.descriptor().id()) + ":" + safe(operator.descriptor().version());
            if (offered == null)
                throw new PackageVerificationException(selection + " does not offer " + id);
            if (!required.getArtifact().equals(offered.getArtifact()))
                throw new PackageVerificationException(selection + " offers artifact " + offered.getArtifact());
            if (!required.getSha256().equals(operator.memberDigests().get(offered.getJar())))
                throw new PackageVerificationException(selection + " supplies a different contract digest for " + offered.getJar());
            if (!offered.getTypes().containsAll(required.getTypes()))
                throw new PackageVerificationException(selection + " does not provide every required contract anchor in " + offered.getJar());
            types.addAll(required.getTypes());
        }
        return Set.copyOf(types);
    }

    private static void validateDistinctMembers(PreparedProduct application, PreparedProduct operator) {
        Map<String, String> digests = new HashMap<>();
        for (String member : application.descriptor().jars()) digests.put(application.memberDigests().get(member), member);
        for (String member : operator.descriptor().jars()) {
            String previous = digests.get(operator.memberDigests().get(member));
            if (previous != null) throw new IllegalArgumentException("Duplicate original JAR in selected Packages: "
                    + previous + " and " + member);
        }
    }
    private static URI source(Path root, String repository, Selection selection, boolean credentialAdmission) {
        String location = selection.location();
        if (location.startsWith("maven:")) {
            ArtifactCoordinate coordinate = ArtifactCoordinate.parse(location.substring(6));
            if (!coordinate.version().equals(selection.version()))
                throw new IllegalArgumentException("Maven locator version differs from selected Package version: " + location);
            if (repository == null || repository.isBlank()) throw new IllegalArgumentException("Maven locator requires repository");
            URI base = uri(repository.endsWith("/") ? repository : repository + "/", credentialAdmission);
            return base.resolve(coordinate.repositoryPath("zip"));
        }
        if (location.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) return uri(location, credentialAdmission);
        return root.resolve(location).normalize().toUri();
    }
    private static URI uri(String value, boolean credentialAdmission) {
        try {
            URI uri = URI.create(value);
            if (!Set.of("https", "http", "file").contains(uri.getScheme().toLowerCase(Locale.ROOT)) || uri.getRawUserInfo() != null
                    || uri.isOpaque() || uri.getRawQuery() != null || uri.getRawFragment() != null || !uri.isAbsolute()
                    || (!uri.getScheme().equals("file") && uri.getHost() == null)
                    || (uri.getScheme().equals("file") && uri.getAuthority() != null))
                throw new IllegalArgumentException("Expected absolute file/HTTP(S) URL without credentials, query or fragment");
            // Authentication admission must see original remote syntax; ordinary locators retain their own contract.
            if (credentialAdmission && !uri.getScheme().equals("file")) RepositoryAuthentication.remoteUri(value);
            return uri.normalize();
        } catch (RuntimeException failure) {
            throw new IllegalArgumentException("Invalid Package location; expected absolute file/HTTP(S) URL without credentials, query or fragment", failure);
        }
    }
    private static Product materialize(Path root, URI source, Selection selection, String role, String expected, boolean checkSource, ProductArchive.Budget budget, boolean retrieve, Duration deadline, RepositoryAuthentication authentication) throws IOException {
        Path packages = root.resolve(".schelm/packages");
        cacheDirectory(root.resolve(".schelm")); cacheDirectory(packages);
        Path path = expected == null ? null : packages.resolve(expected).resolve("product.zip");
        if (path != null && Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            cacheDirectory(path.getParent());
            if (checkSource && source.getScheme().equals("file")) {
                Path probe = Files.createTempFile(packages, ".source-", ".zip");
                try {
                    downloadSelected(source, probe, selection, role, deadline, authentication);
                    verifyDigest(probe, expected, selection, role, "local source " + safeSource(source), false);
                } finally { Files.deleteIfExists(probe); }
            }
            verify(path, expected, selection, role);
            return new Product(expected, prepare(root, path, source, expected, budget));
        }
        if (!retrieve) throw new IllegalArgumentException("Missing locally resolved Package archive; run resolve and review the lock");
        Path temporary = Files.createTempFile(packages, ".download-", ".zip");
        Throwable primary = null;
        try {
            downloadSelected(source, temporary, selection, role, deadline, authentication);
            if (Files.size(temporary) > ProductArchive.MAX_ARCHIVE_BYTES) throw new IllegalArgumentException("Oversized Package archive: " + source);
            String digest = digest(temporary);
            if (expected != null && !expected.equals(digest))
                throw mismatch(selection, role, "source " + safeSource(source), expected, digest, false);
            path = packages.resolve(digest).resolve("product.zip");
            cacheDirectory(path.getParent());
            if (Files.exists(path)) verify(path, digest, selection, role);
            else Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
            return new Product(digest, prepare(root, path, source, digest, budget));
        } catch (IOException | RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally { deleteTemporary(temporary, primary); }
    }
    /** Preserve the original transfer/verification graph if local temporary cleanup also fails. */
    static void deleteTemporary(Path path, Throwable primary) throws IOException {
        try { Files.deleteIfExists(path); }
        catch (IOException | RuntimeException | Error cleanup) {
            if (primary == null) throw cleanup;
            if (primary != cleanup) primary.addSuppressed(cleanup);
        }
    }
    private static ProductArchive.Preparation prepare(Path root, Path archive, URI source, String digest, ProductArchive.Budget budget) throws IOException {
        Path parent = root.resolve(".schelm/prepared");
        cacheDirectory(root.resolve(".schelm")); cacheDirectory(parent);
        return ProductArchive.prepare(archive, parent.resolve(digest), source + "#sha256=" + digest, budget, digest);
    }
    private static void cacheDirectory(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))
                throw new IOException("Package cache path is not a real directory: " + path);
        } else Files.createDirectory(path);
    }
    /** Internal test seam; destination is always a temporary transfer file, never a published product. */
    static void download(URI source, Path destination, Duration deadline) throws IOException {
        download(source, destination, deadline, null);
    }
    static void download(URI source, Path destination, Duration deadline, RepositoryAuthentication authentication) throws IOException {
        boolean admitted = authentication != null && authentication.admits(source);
        try {
            if (source.getScheme().equals("file")) {
                Path file = Path.of(source);
                if (!Files.isRegularFile(file)) throw new PackageTransferException(PackageTransferException.Kind.LOCAL_INPUT, null, new NoSuchFileException(file.toString()));
                try { if (Files.size(file) > ProductArchive.MAX_ARCHIVE_BYTES) throw oversized(source); }
                catch (PackageTransferException failure) { throw failure; }
                catch (IOException failure) { throw new PackageTransferException(PackageTransferException.Kind.LOCAL_INPUT, null, failure); }
                try (InputStream input = localInput(file); OutputStream output = Files.newOutputStream(destination)) {
                    byte[] buffer = new byte[65536]; long count = 0;
                    for (int size; (size = readLocal(input, buffer)) != -1;) {
                        count += size;
                        if (count > ProductArchive.MAX_ARCHIVE_BYTES) throw oversized(source);
                        output.write(buffer, 0, size);
                    }
                }
                return;
            }
            receive(source, destination, deadline, admitted ? authentication : null);
        } catch (IOException | RuntimeException failure) {
            deleteTemporary(destination, failure);
            if (admitted && !(failure instanceof CredentialFailure)) throw new CredentialFailure(CredentialFailure.Kind.TRANSFER, failure);
            throw failure;
        }
    }

    private static void receive(URI source, Path destination, Duration deadline, RepositoryAuthentication authentication) throws IOException {
        var tls = new javax.net.ssl.SSLParameters();
        tls.setEndpointIdentificationAlgorithm("HTTPS");
        HttpClient client = HttpClient.newBuilder().sslParameters(tls).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15)).build();
        var subscriber = new java.util.concurrent.atomic.AtomicReference<LimitedFileSubscriber>();
        var stopped = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        java.util.concurrent.CompletableFuture<HttpResponse<Path>> transfer = null;
        Throwable abort = null;
        try {
            var builder = HttpRequest.newBuilder(source).timeout(Duration.ofSeconds(60)).GET();
            if (authentication != null) builder.header("Authorization", authentication.authorization());
            HttpRequest request = builder.build();
            long expires = System.nanoTime() + deadline.toNanos();
            transfer = client.sendAsync(request, info -> {
                var body = new LimitedFileSubscriber(info, source, destination);
                subscriber.set(body);
                Throwable failure = stopped.get();
                if (failure != null) body.cancel(failure);
                return body;
            });
            long remaining = expires - System.nanoTime();
            if (remaining <= 0) throw new java.util.concurrent.TimeoutException();
            transfer.get(remaining, java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException failure) {
            abort = new PackageTransferException(PackageTransferException.Kind.TIMEOUT, null, failure);
            throw (IOException) abort;
        } catch (InterruptedException failure) {
            abort = new PackageTransferException(PackageTransferException.Kind.INTERRUPTED, null, failure);
            Thread.currentThread().interrupt();
            throw (IOException) abort;
        } catch (java.util.concurrent.ExecutionException failure) {
            abort = failure.getCause();
            if (abort instanceof PackageTransferException transferFailure) throw transferFailure;
            if (abort instanceof HttpTimeoutException)
                throw new PackageTransferException(PackageTransferException.Kind.TIMEOUT, null, abort);
            if (abort instanceof java.net.ConnectException || abort instanceof java.net.UnknownHostException)
                throw new PackageTransferException(PackageTransferException.Kind.CONNECTION, null, abort);
            if (abort instanceof javax.net.ssl.SSLException)
                throw new PackageTransferException(PackageTransferException.Kind.TLS, null, abort);
            if (abort instanceof IOException io) throw io;
            if (abort instanceof RuntimeException runtime) throw runtime;
            throw new IOException("Cannot retrieve " + source, abort);
        } finally {
            if (abort != null) {
                stopped.set(abort);
                var body = subscriber.get();
                if (body != null) body.cancel(abort);
                if (transfer != null) transfer.cancel(true);
            }
            // This one-request client must not wait indefinitely in close() after a stalled body.
            client.shutdownNow();
        }
    }

    /** Count body bytes before file writes and allow the deadline thread to close an active subscriber. */
    private static final class LimitedFileSubscriber implements HttpResponse.BodySubscriber<Path> {
        private final HttpResponse.BodySubscriber<Path> target;
        private final java.util.concurrent.CompletableFuture<Path> body = new java.util.concurrent.CompletableFuture<>();
        private final URI source;
        private java.util.concurrent.Flow.Subscription subscription;
        private long count;
        private boolean finished;
        private Throwable cancellation;

        LimitedFileSubscriber(HttpResponse.ResponseInfo info, URI source, Path destination) {
            this.source = source;
            target = HttpResponse.BodySubscribers.ofFile(destination);
            target.getBody().whenComplete((path, failure) -> {
                synchronized (this) {
                    if (cancellation != null) return; // cancel() completes only after delegate file closure.
                    finished = true;
                    if (failure == null) body.complete(path); else body.completeExceptionally(failure);
                }
            });
            if (info.statusCode() != 200) cancel(new PackageTransferException(
                    PackageTransferException.Kind.HTTP_RESPONSE, info.statusCode(), null));
            else if (info.headers().firstValueAsLong("Content-Length").orElse(-1) > ProductArchive.MAX_ARCHIVE_BYTES) cancel(oversized(source));
        }
        @Override public java.util.concurrent.CompletionStage<Path> getBody() { return body; }
        @Override public synchronized void onSubscribe(java.util.concurrent.Flow.Subscription value) {
            if (finished) { value.cancel(); return; }
            subscription = value;
            target.onSubscribe(value);
        }
        @Override public synchronized void onNext(List<java.nio.ByteBuffer> buffers) {
            if (finished) return;
            for (var buffer : buffers) count += buffer.remaining();
            if (count > ProductArchive.MAX_ARCHIVE_BYTES) cancel(oversized(source)); else target.onNext(buffers);
        }
        synchronized void cancel(Throwable failure) {
            if (finished) return;
            finished = true;
            cancellation = failure;
            if (subscription != null) {
                subscription.cancel();
                target.onError(failure); // Closes the file before temporary-file cleanup.
            }
            body.completeExceptionally(failure);
        }
        @Override public synchronized void onError(Throwable failure) {
            cancel(new PackageTransferException(PackageTransferException.Kind.BODY, null, failure));
        }
        @Override public synchronized void onComplete() {
            if (finished) return;
            finished = true;
            target.onComplete();
        }
    }
    private static InputStream localInput(Path file) throws IOException {
        try { return Files.newInputStream(file); }
        catch (IOException failure) { throw new PackageTransferException(PackageTransferException.Kind.LOCAL_INPUT, null, failure); }
    }
    private static int readLocal(InputStream input, byte[] buffer) throws IOException {
        try { return input.read(buffer); }
        catch (IOException failure) { throw new PackageTransferException(PackageTransferException.Kind.LOCAL_INPUT, null, failure); }
    }
    private static IOException oversized(URI source) {
        return new PackageTransferException(PackageTransferException.Kind.ARCHIVE_LIMIT, null,
                new IllegalArgumentException("Oversized Package archive: " + source));
    }
    private static void verify(Path path, String expected, Selection selection, String role) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("Cached archive is not a regular file: " + path);
        if (Files.size(path) > ProductArchive.MAX_ARCHIVE_BYTES) throw new IllegalArgumentException("Oversized Package archive: " + path);
        verifyDigest(path, expected, selection, role, "cached archive " + path, true);
    }
    private static void verifyDigest(Path path, String expected, Selection selection, String role, String location, boolean cache) throws IOException {
        String actual = digest(path);
        if (!expected.equals(actual)) throw mismatch(selection, role, location, expected, actual, cache);
    }
    private static PackageVerificationException mismatch(Selection selection, String role, String location, String expected, String actual, boolean cache) {
        return new PackageVerificationException("Checksum mismatch for " + selectedLabel(selection, role) + " at " + safe(location)
                + ": expected SHA-256 " + expected + ", actual SHA-256 " + actual + ". "
                + (cache ? "Restore the reviewed cached archive or retrieve the pinned product into a manually cleared affected cache entry; keep schelm.lock."
                : "Restore the pinned source bytes. To intentionally select rebuilt products, remove only schelm.lock, run 'schelm resolve <checkout>', then review and commit the new lock; keep .schelm."));
    }
    private static void downloadSelected(URI source, Path destination, Selection selection, String role, Duration deadline, RepositoryAuthentication authentication) throws IOException {
        try { download(source, destination, deadline, authentication); }
        catch (IOException failure) {
            if (!source.getScheme().equals("file")) throw failure;
            throw new PackageVerificationException("Cannot read local source for " + selectedLabel(selection, role) + " at " + safeSource(source)
                    + ". Restore the selected local Package for resolve; use 'schelm render <checkout> -e <environment>' for verified pinned cache replay only when the complete pinned cache is available.", failure);
        }
    }
    private static String selectedLabel(Selection selection, String role) {
        return role + " Package '" + safe(selection.id()) + ":" + safe(selection.version()) + "'";
    }
    private static String safeSource(URI source) {
        // HTTP paths may themselves contain retrieval secrets. Never project them into normal diagnostics.
        return safe(source.getScheme().equals("file") ? Path.of(source).toString()
                : source.getScheme() + "://" + source.getRawAuthority() + "/[path omitted]");
    }
    private static String safe(String value) {
        StringBuilder result = new StringBuilder();
        value.codePoints().limit(512).forEach(point -> {
            if (Character.isISOControl(point)) result.append(String.format("\\u%04x", point));
            else result.appendCodePoint(point);
        });
        return result.toString();
    }
    private static String digest(Path path) throws IOException {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (InputStream stream = Files.newInputStream(path)) {
                byte[] buffer = new byte[65536];
                for (int count; (count = stream.read(buffer)) != -1;) hash.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static void selected(Product product, Selection selection, String kind) {
        ProductDescriptor d = product.descriptor();
        if (!kind.equals(d.kind()) || !selection.id().equals(d.id()) || !selection.version().equals(d.version()))
            throw new IllegalArgumentException(kind + "Package expected " + selection.id() + ":" + selection.version()
                    + ", found " + d.kind() + " " + d.id() + ":" + d.version());
    }
    private static void validateClasses(List<Product> products) {
        Map<String, Path> classes = new HashMap<>();
        ClassLoader provided = PackageResolver.class.getClassLoader();
        for (Product product : products) for (var entry : product.preparation().classes().entrySet()) {
            String name = entry.getKey();
            Path owner = product.prepared().directory().resolve(entry.getValue());
            Path previous = classes.putIfAbsent(name, owner);
            if (previous != null) throw new IllegalArgumentException("Colliding class " + name + " in " + previous + " and " + owner);
            if (provided.getResource(name) != null)
                throw new IllegalArgumentException("Package class collides with provided runtime: " + name + " in " + owner);
        }
    }
    private static Map<String, String> headers(Selection application, Selection operator, String operatorProfile) {
        Map<String, String> headers = new TreeMap<>();
        headers.put("format", ProductDescriptor.FORMAT); headers.put("runtime", ProductDescriptor.RUNTIME);
        headers.put("application.id", application.id()); headers.put("application.version", application.version());
        headers.put("operator.profile", operatorProfile);
        headers.put("operator.id", operator.id()); headers.put("operator.version", operator.version());
        return headers;
    }
    private static Properties readProperties(InputStream stream, String source) throws IOException {
        Properties result = new Properties() {
            @Override public synchronized Object put(Object key, Object value) {
                if (containsKey(key)) throw new IllegalArgumentException("Duplicate property '" + key + "' in " + source);
                return super.put(key, value);
            }
        };
        result.load(new InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
        return result;
    }
    private static Map<String, String> readLock(Path path, Selection application, Selection operator, String operatorProfile) throws IOException {
        Properties properties;
        try (InputStream stream = Files.newInputStream(path)) { properties = readProperties(stream, path.toString()); }
        Map<String, String> headers = headers(application, operator, operatorProfile);
        Set<String> expected = new HashSet<>(headers.keySet()); expected.addAll(Set.of("application.sha256", "operator.sha256"));
        if (!properties.stringPropertyNames().equals(expected))
            throw new IllegalArgumentException("schelm.lock must pin exactly the two selected products and format/runtime context");
        for (var header : headers.entrySet())
            if (!header.getValue().equals(properties.getProperty(header.getKey())))
                throw new IllegalArgumentException("schelm.lock differs from descriptor/contract at '" + header.getKey() + "'; review an explicit re-resolution");
        Map<String, String> pins = new HashMap<>();
        for (String key : List.of("application.sha256", "operator.sha256")) {
            String hash = properties.getProperty(key);
            if (!hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid SHA-256 pin for " + key);
            pins.put(key, hash);
        }
        return Map.copyOf(pins);
    }
    private static void writeLock(Path path, Selection application, Selection operator, String operatorProfile, String appHash, String opsHash) throws IOException {
        Map<String, String> entries = new TreeMap<>(headers(application, operator, operatorProfile));
        entries.put("application.sha256", appHash); entries.put("operator.sha256", opsHash);
        publishLock(path, entries, "Schelm finished product lock; review and commit with schelm.yaml.");
    }

    private static void publishLock(Path path, Map<String, String> entries, String comment) throws IOException {
        StringBuilder text = new StringBuilder("# ").append(comment).append('\n');
        entries.forEach((key, value) -> text.append(escape(key)).append('=').append(escape(value)).append('\n'));
        Path temporary = Files.createTempFile(path.getParent(), ".schelm-lock-", ".tmp");
        try {
            Files.writeString(temporary, text);
            // Create once: a concurrent resolve must never replace an already reviewed lock.
            Files.createLink(path, temporary);
        } finally { Files.deleteIfExists(temporary); }
    }
    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                .replace("=", "\\=").replace(":", "\\:").replace(" ", "\\ ").replace("#", "\\#").replace("!", "\\!");
    }
}
