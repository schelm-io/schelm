// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.function.Function;

/** One resolve-only Basic binding. Holds references, never credential values or deployment inputs. */
public final class RepositoryAuthentication {
    public static final int MAX_COMPONENT_BYTES = 4096;
    private final URI scope;
    private final List<String> scopeSegments;
    private final Reference username, password;
    private final Function<String, String> environment;

    private record Reference(String env, Path file) {}

    private RepositoryAuthentication(URI scope, Reference username, Reference password, Function<String, String> environment) {
        this.scope = scope;
        this.scopeSegments = segments(scope);
        this.username = username;
        this.password = password;
        this.environment = Objects.requireNonNull(environment);
    }

    /** Null means deliberately anonymous. Validate metadata only: no file or variable content is read. */
    public static RepositoryAuthentication binding(String scope, String usernameEnv, String usernameFile,
                                                    String passwordEnv, String passwordFile, Function<String, String> environment) {
        if (scope == null && usernameEnv == null && usernameFile == null && passwordEnv == null && passwordFile == null) return null;
        try {
            URI uri = remoteUri(scope);
            if (!uri.getScheme().equalsIgnoreCase("https") || !uri.getRawPath().endsWith("/"))
                throw new IllegalArgumentException("HTTPS repository scope requires an explicit path ending in slash");
            return new RepositoryAuthentication(uri, reference(usernameEnv, usernameFile), reference(passwordEnv, passwordFile), environment);
        } catch (RuntimeException failure) { throw new CredentialFailure(CredentialFailure.Kind.CONFIGURATION, failure); }
    }

    private static Reference reference(String env, String file) {
        if ((env == null) == (file == null)) throw new IllegalArgumentException("Exactly one reference required");
        if (env != null && !env.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("Invalid environment reference");
        if (file != null && (file.isBlank() || file.startsWith("op://"))) throw new IllegalArgumentException("Expected a local file reference");
        return new Reference(env, file == null ? null : Path.of(file));
    }

    /** Reject evidence of ambiguous remote paths before URI.resolve/normalize can remove it. */
    static URI remoteUri(String text) {
        URI uri = URI.create(Objects.requireNonNull(text));
        String scheme = uri.getScheme(), path = uri.getRawPath(), host = uri.getHost();
        if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
                || uri.isOpaque() || host == null || host.endsWith(".") || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getRawAuthority().contains("%") || uri.getRawAuthority().endsWith(":") || uri.getPort() == 0 || uri.getPort() > 65535
                || path == null || path.contains("%") || path.contains("\\") || path.contains("//") || path.contains(";")
                || path.codePoints().anyMatch(c -> c < 0x21 || c > 0x7e)
                || Arrays.stream(path.split("/", -1)).anyMatch(p -> p.equals(".") || p.equals("..")))
            throw new IllegalArgumentException("Expected unambiguous absolute HTTP(S) repository/artifact URI");
        return uri;
    }

    public boolean admits(URI artifact) {
        // Also validate callable inputs; callers cannot bypass admission by constructing their own URI.
        if ("file".equalsIgnoreCase(artifact.getScheme())) return false;
        URI target = remoteUri(artifact.toString());
        List<String> targetSegments = segments(target);
        return target.getScheme().equalsIgnoreCase("https") && scope.getHost().equalsIgnoreCase(target.getHost())
                && port(scope) == port(target) && targetSegments.size() > scopeSegments.size()
                && targetSegments.subList(0, scopeSegments.size()).equals(scopeSegments);
    }

    private static List<String> segments(URI uri) {
        return Arrays.stream(uri.getRawPath().split("/", -1)).filter(segment -> !segment.isEmpty()).toList();
    }

    // Evaluate both admissions so invalid URI syntax on either selection is reported.
    @SuppressWarnings("java:S2178")
    void requireSelected(URI application, URI operator) {
        try {
            if (!(admits(application) | admits(operator))) throw new IllegalArgumentException("Scope covers no selected remote Package");
        } catch (RuntimeException failure) { throw new CredentialFailure(CredentialFailure.Kind.CONFIGURATION, failure); }
    }

    private static int port(URI uri) { return uri.getPort() == -1 ? 443 : uri.getPort(); }

    /** Called immediately before one admitted retrieval. No retained header, credential cache or fallback. */
    String authorization() {
        try {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Credential request interrupted");
            String user = read(username);
            content(user, true);
            String secret = read(password);
            content(secret, false);
            return "Basic " + Base64.getEncoder().encodeToString((user + ":" + secret).getBytes(StandardCharsets.US_ASCII));
        } catch (IOException | RuntimeException failure) {
            if (failure instanceof java.nio.channels.ClosedByInterruptException) {
                var interrupted = new java.util.concurrent.CancellationException("Credential input interrupted");
                interrupted.initCause(failure);
                throw new CredentialFailure(CredentialFailure.Kind.INPUT, interrupted);
            }
            throw new CredentialFailure(CredentialFailure.Kind.INPUT, failure);
        }
    }

    private String read(Reference source) throws IOException {
        if (source.env() != null) return environment.apply(source.env());
        Path file = source.file();
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file))
            throw new IOException("Expected readable regular credential file");
        // Also reject files with no read bits when a privileged process could otherwise bypass them.
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS);
            if (Collections.disjoint(permissions, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ)))
                throw new IOException("Credential file has no read permission");
        }
        byte[] bytes;
        try (var input = Files.newByteChannel(file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            ByteBuffer buffer = ByteBuffer.allocate(MAX_COMPONENT_BYTES + 1);
            while (buffer.hasRemaining() && input.read(buffer) != -1) { /* bounded even if the file grows */ }
            if (buffer.position() > MAX_COMPONENT_BYTES) throw new IOException("Credential file exceeds size limit");
            buffer.flip(); bytes = new byte[buffer.remaining()]; buffer.get(bytes);
        }
        String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if (value.endsWith("\n")) {
            value = value.substring(0, value.length() - 1);
            if (value.endsWith("\r")) value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static void content(String value, boolean username) {
        if (value == null || value.isEmpty() || value.length() > MAX_COMPONENT_BYTES
                || value.chars().anyMatch(c -> c < 0x20 || c > 0x7e || (username && c == ':')))
            throw new IllegalArgumentException("Expected nonempty printable US-ASCII credential component");
    }

    @Override public String toString() { return "RepositoryAuthentication[references only]"; }
}
