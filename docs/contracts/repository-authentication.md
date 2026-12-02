# Repository authentication

## Ownership and use

Only explicit `resolve` retrieves Packages. `render` and `schemas` use verified
cached archives and reviewed pins; missing archives/pins require resolve/review.
Credentials belong to the retrieval infrastructure. They never enter deployment
Models, Supplier semantics, Schema/converter inputs or renderer/Script bindings.
Normal workload Models carry Secret references; deployment tooling supplies
their values later. Ordinary authored Model/converter diagnostics remain useful.
Trusted executable code is not sandboxed; no JVM secure-erasure guarantee is made.

One optional binding covers one HTTPS repository, potentially serving both
Application and Operator. CLI arguments contain references, never passwords or
tokens. For example, with the external tool responsible for injecting the two
named variables:

```sh
schelm resolve ./gitops \
  --repository-auth-scope https://repo.example.invalid/repository/schelm/ \
  --repository-username-env SCHELM_REPO_USER \
  --repository-password-env SCHELM_REPO_PASSWORD
```

`--repository-username-file /mounted/user` and
`--repository-password-file /mounted/password` select mounted files instead.
Either component can independently use env or file: all four combinations are
supported. File references are relative to the caller working directory.
Exactly one explicitly named reference is required per component. An absent
binding means deliberate anonymous access; orphan/incomplete/conflicting
bindings fail configuration (3). There are no implicit names, ambient scans,
provider discovery or `op://` interpretation. Tools such as `op run` own injection;
ScHelm has no provider dependency or login step.

Binding metadata is validated without reading credential values. It must admit
at least one selected remote product before any credential read or request.
Matching happens on the final URI after Maven-layout expansion, so callers do
not repeat version-specific URLs. The HTTPS scheme, case-insensitive host,
effective port (443 when omitted) and complete path segment boundary must match.
The scope requires an explicit path ending in `/` and admits at least one further
artifact segment; a root `/` scope deliberately admits that HTTPS origin.
For example, `/repository/schelm/` excludes `/repository/schelm-extra/` and
`/repository/sibling/`. Other ports/hosts and HTTP never receive credentials.
A separately selected anonymous HTTP(S) or local Package is supported.

With an active binding, original remote locators/bases and scope are checked
before URI normalization/expansion can hide evidence, and final expanded URIs
are checked for credential admission. This conservatively rejects percent-encoded
paths, dot segments, repeated path slashes, semicolon parameters, non-ASCII paths, userinfo,
queries/fragments, trailing-dot hosts, IPv6 interface/zone identifiers,
empty/zero/out-of-range ports and opaque URI forms. Without a binding, anonymous resolve and cache-only render/schemas
retain the ordinary locator contract, including valid percent-encoded artifact
paths; authentication restrictions do not apply to those operations. Use
unambiguous repository paths for credential admission. Standard certificate-chain
and HTTPS hostname verification remain required. Every redirect is rejected,
including same-origin, without following or forwarding credentials.

## Credential content and lifecycle

Credential values are read immediately before an admitted request needing
retrieval. Help/version, verified warm caches, render and schemas read none.
There is no anonymous retry for missing/invalid input, 401 or 403 and no credential
cache. Rotation changes only the next request's Authorization value; reviewed
identity, version, content pins, trust and lock files retain their authority.

Keep mounted credential files outside the checkout, cache and publication paths.
This avoids accidental retention in checkout artifacts or interference from
ScHelm-owned cache cleanup and complete-directory publication. Credentials stay
caller-owned infrastructure inputs.

Each mounted file is a readable nonsymlink regular file of at most **4096 bytes**,
including any terminal newline. Reads remain bounded if the file grows. Decode
strict UTF-8, rejecting malformed sequences and BOM content. One optional final
LF or CRLF is removed for mounted files only; lone CR, additional/embedded
newlines and all other controls fail. No other trimming or normalization occurs.
Environment values have no newline convention and the same 4096-character cap.

The concrete first-slice wire policy is **nonempty printable US-ASCII** for both
components (space through `~`). Username excludes colon; password permits colon.
Leading/trailing spaces are preserved, even an all-space component. Non-ASCII
content fails owned-input status (4) explicitly; it is never guessed, normalized,
replaced or negotiated.

[RFC 7617 §2](https://www.rfc-editor.org/rfc/rfc7617.html#section-2) leaves the
default non-ASCII encoding undefined but requires US-ASCII compatibility. Its
`charset=UTF-8` challenge convention also entails NFC expectations; this slice
does not negotiate or normalize. As concrete primary tool evidence,
[OpenJDK 21 AuthenticationFilter](https://github.com/openjdk/jdk21u/blob/master/src/java.net.http/share/classes/jdk/internal/net/http/AuthenticationFilter.java)
uses ISO-8859-1 by default and UTF-8 for an explicit challenge charset. That is
evidence against silently assuming one universal non-ASCII default, not an
adoption of JDK challenge/authenticator behavior. All supported ScHelm inputs
have the same bytes under both encodings. The exact header is `Basic ` followed
by standard Base64 of the US-ASCII `username:password` octets. The existing
bounded body subscriber, total deadline/cancellation, archive verification and
cache publication remain the transport authority.

## Diagnostics and retained state

Original throwable/cause/suppressed identities are preserved internally.
Credential-owned technical errors expose bounded types/frames and fixed facts,
including HTTP status, without remote/JDK exception messages or response headers.
The policy follows credential-sensitive cause/suppressed subtrees and their
ancestors, whose messages can copy cause text. The same bounded ownership
inspection guards default/quiet verification advice before any copied Throwable
message is admitted; unaffected ordinary verification advice remains visible.
Cycles and truncated graphs never fall back to raw recursive printing. Independent ordinary branches and ordinary
Model/converter/publication diagnostic policies remain intact. No token/string
replacement redactor or universal sanitized exception policy is introduced.

ScHelm controls its executable-owned logging and transport initialization. It
suppresses JDK HTTP/JSSE wire-debug settings, including settings injected through
`JAVA_TOOL_OPTIONS`, before initializing its transport, and retains its owned
logging provider. No raw sensitive request, header or throwable is sent to an
alternate owned logger/writer. This does not promise suppression of arbitrary
JVM agents, startup diagnostics or facilities initialized before ScHelm's entry
point. The JVM may emit its own `Picked up JAVA_TOOL_OPTIONS` notice. Callable/
embedding hosts retain responsibility for global JVM logging and TLS setup.

Values and derived Basic representations are excluded from stdout, stderr,
technical traces, lock/cache metadata, prepared provenance, SBOMs and rendered
artifacts. Only public locator metadata reaches provenance. The qualification
uses synthetic canaries and scans decompressed retained artifacts too. Existing
exit statuses apply: configuration 3, owned credential input 4, typed remote 7,
temporary 8, local output 11, interruption 12, publication 20/21 according to the
actual outcome. There is no auth-specific status or generic IOException inference.

No multiple-binding registry/precedence, auth/secret SPI, store, automatic login,
Bearer/OCI negotiation, render-secret channel or dependency adoption belongs to
this slice.
