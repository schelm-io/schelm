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

    public enum LockPolicy { OPTIONAL, REQUIRED }
    public enum AdmissionAction { REPLAY, RESOLVE, WRITE_LOCK }
    public enum Proof { VERIFIED_LOCK, VERIFIED_LOCAL_SELECTION }

    /** One role's selection and owned pin location. Only the Operator has a profile. */
    public record PackagePin(Selection selection, String repository, Path path, String target, String profile) {}

    /** Actual verified bytes and, when applicable, the checkout-relative reviewed pin. */
    public record AdmittedPackage(PreparedProduct product, Path lock) {
        public Proof proof() { return lock == null ? Proof.VERIFIED_LOCAL_SELECTION : Proof.VERIFIED_LOCK; }
        public String descriptorSha256() { return product.memberDigests().get(ProductDescriptor.PATH); }
    }

    /** The Application is absent for intrinsic Operations. */
    public record Admission(String stage, LockPolicy lockPolicy, AdmittedPackage application, AdmittedPackage operator) {}

    @FunctionalInterface
    public interface BeforeLockWrite {
        void verify() throws IOException;
    }

    /**
     * Admit the selected scope using its independent proofs. Only WRITE_LOCK can replace or create
     * an owned pin: the Application for a pair, or the Operator for intrinsic Operations.
     */
    public static Admission admit(Path checkout, String stage, LockPolicy policy, PackagePin application, PackagePin operator,
                                  AdmissionAction action, RepositoryAuthentication authentication, BeforeLockWrite beforeWrite) {
        if (operator.profile() == null || operator.profile().isBlank()
                || application != null && (application.profile() != null || application.path().equals(operator.path())))
            throw new IllegalArgumentException("Admission requires distinct Package pins and an Operator profile");
        if (action == AdmissionAction.WRITE_LOCK) Objects.requireNonNull(beforeWrite);
        if (action == AdmissionAction.REPLAY && authentication != null)
            throw new IllegalArgumentException("Replay cannot use repository credentials");
        Path root = checkout.toAbsolutePath().normalize();
        var appSource = application == null ? null : locate(root, application, authentication);
        var opsSource = locate(root, operator, authentication);
        if (authentication != null)
            authentication.requireSelected(appSource == null ? new URI[]{opsSource.source()} : new URI[]{appSource.source(), opsSource.source()});
        try {
            if (action == AdmissionAction.REPLAY)
                return admitScope(root, stage, policy, appSource, opsSource, action, null, null);
            return PackageAdmissionFiles.withWriter(root,
                    () -> admitScope(root, stage, policy, appSource, opsSource, action, authentication, beforeWrite));
        } catch (IOException failure) {
            throw new PackageVerificationException("Cannot verify or publish Package evidence for stage " + safe(stage), failure);
        }
    }

    private record LocatedPin(PackagePin pin, URI source) {}

    private static Admission admitScope(Path root, String stage, LockPolicy policy, LocatedPin application, LocatedPin operator,
                                        AdmissionAction action, RepositoryAuthentication authentication, BeforeLockWrite beforeWrite) throws IOException {
        boolean paired = application != null;
        boolean write = action == AdmissionAction.WRITE_LOCK;
        boolean retrieve = action != AdmissionAction.REPLAY;
        var app = paired ? PackageAdmissionFiles.pin(root, "application", stage, policy, application.pin(), write) : null;
        var ops = PackageAdmissionFiles.pin(root, "operator", stage, policy, operator.pin(), write && !paired);
        var index = new PackageAdmissionFiles.Index(root);
        var budget = new ProductArchive.Budget();
        Product appProduct = paired ? admitProduct(root, app, application.source(), index, budget, retrieve, authentication) : null;
        Product opsProduct = admitProduct(root, ops, operator.source(), index, budget, retrieve, authentication);
        validateScope(appProduct, opsProduct);

        if (retrieve && Thread.currentThread().isInterrupted())
            throw new java.util.concurrent.CancellationException("Invocation interrupted before publishing Package evidence");
        var owned = paired ? app : ops;
        if (write) {
            beforeWrite.verify();
            owned.checkUnchanged(root);
            if (paired) ops.checkUnchanged(root);
        }
        if (retrieve) index.publish();
        if (write) owned.publish(root, paired ? appProduct.digest() : opsProduct.digest());
        return new Admission(stage, policy, paired ? app.proof(root, appProduct.prepared()) : null,
                ops.proof(root, opsProduct.prepared()));
    }

    private static LocatedPin locate(Path root, PackagePin pin, RepositoryAuthentication authentication) {
        try {
            return new LocatedPin(pin, source(root, pin.repository(), pin.selection(), authentication != null));
        } catch (CredentialFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            if (authentication != null) throw new CredentialFailure(CredentialFailure.Kind.CONFIGURATION, failure);
            throw failure;
        }
    }

    private static Product admitProduct(Path root, PackageAdmissionFiles.Pin pin, URI source, PackageAdmissionFiles.Index index,
                                        ProductArchive.Budget budget, boolean retrieve, RepositoryAuthentication authentication) throws IOException {
        String digest = pin.digest();
        String key = digest == null ? PackageAdmissionFiles.selectionKey(pin.role(), pin.selection(), source) : null;
        if (key != null) digest = index.find(key);
        if (digest == null && !retrieve)
            throw new PackageVerificationException("Missing local Package selection for " + selectedLabel(pin.selection(), pin.role())
                    + "; run schelm resolve for the selected scope");
        Product product = materialize(root, source, pin.selection(), pin.role(), digest, retrieve,
                budget, retrieve, Duration.ofSeconds(60), authentication);
        selected(product, pin.selection(), pin.role());
        if (key != null && !pin.write()) index.record(key, product.digest());
        return product;
    }

    private static void validateScope(Product app, Product ops) {
        if (app == null) {
            validateClasses(List.of(ops));
            return;
        }
        admittedContractTypes(app.prepared(), ops.prepared());
        validateClasses(List.of(app, ops));
        validateDistinctMembers(app.prepared(), ops.prepared());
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
            validateScope(app, ops);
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
        if (!retrieve) throw new PackageVerificationException("Missing locally resolved Package archive for "
                + selectedLabel(selection, role) + "; run schelm resolve to restore the expected archive");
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
    static void cacheDirectory(Path path) throws IOException {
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
                + (cache ? "Clear only the affected cache entry, then run schelm resolve to restore the expected archive."
                : "Restore the expected source bytes or publish and select a new Package version."));
    }
    private static void downloadSelected(URI source, Path destination, Selection selection, String role, Duration deadline, RepositoryAuthentication authentication) throws IOException {
        try { download(source, destination, deadline, authentication); }
        catch (IOException failure) {
            if (!source.getScheme().equals("file")) throw failure;
            throw new PackageVerificationException("Cannot read local source for " + selectedLabel(selection, role) + " at " + safeSource(source)
                    + ". Restore the selected local Package for resolve; cached replay requires the complete verified ZIP.", failure);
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
    static String safe(String value) {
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
    static Properties readProperties(InputStream stream, String source) throws IOException {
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
    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                .replace("=", "\\=").replace(":", "\\:").replace(" ", "\\ ").replace("#", "\\#").replace("!", "\\!");
    }
}
