// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import io.schelm.distribution.PackageResolver.Admission;
import io.schelm.distribution.PackageResolver.AdmittedPackage;
import io.schelm.runtime.ManagedMember;
import io.schelm.runtime.PreparationCompleteness.*;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Comparator.comparing;
import static java.util.Comparator.nullsFirst;

/** Stable CLI projection of the admitted scope and the runtime's declared evidence. */
final class OperationsInspectionReport {
    private static final JsonFactory JSON = new JsonFactory();
    private static final Comparator<String> STRINGS = nullsFirst(Comparator.naturalOrder());
    private static final Comparator<Member> MEMBERS = nullsFirst(comparing(Member::path, STRINGS)
            .thenComparing(Member::sha256, STRINGS));
    private static final Comparator<Type> TYPES = comparing(Type::name).thenComparing(Type::member, MEMBERS);
    private static final Comparator<Occurrence> OCCURRENCES = comparing(Occurrence::mount, STRINGS)
            .thenComparing(Occurrence::sourceMember, STRINGS).thenComparing(Occurrence::sourceType, TYPES)
            .thenComparing(Occurrence::viewJar, MEMBERS);
    private static final Comparator<InputId> INPUTS = comparing(InputId::occurrence, OCCURRENCES)
            .thenComparing(input -> input.declaration().owner())
            .thenComparingInt(input -> input.declaration().argument())
            .thenComparing(input -> input.declaration().member())
            .thenComparing(input -> input.declaration().jarSha256(), STRINGS);
    private static final Comparator<Alias> ALIASES = comparing(Alias::contract, TYPES)
            .thenComparing(Alias::key, STRINGS).thenComparing(Alias::publicationOrigin, STRINGS);

    private final CheckoutSelection selection;
    private final CheckoutRelease release;
    private final Admission admission;
    private final GitOpsRenderer.ModelFiles files;
    private final Report report;
    private final Assessment assessment;
    private final Map<Occurrence, Integer> occurrences = new LinkedHashMap<>();
    private final List<SourceInput> sources;
    private final List<Binding> bindings;
    private final List<InventoryFact> originals;
    private final List<PendingPublication> pending;
    private final List<Conflict> conflicts;
    private final List<UnverifiedAssignment> unverified;
    private final List<Problem> problems;
    private final Map<Status, Long> bindingCounts;
    private final Map<Status, Long> sourceCounts;

    OperationsInspectionReport(CheckoutSelection selection, CheckoutRelease release, Admission admission,
                               GitOpsRenderer.ModelFiles files, Report report) {
        this.selection = selection;
        this.release = release;
        this.admission = admission;
        this.files = files;
        this.report = report;
        assessment = report.assessment();
        sources = report.sources().stream().sorted(comparing(SourceInput::id, INPUTS)).toList();
        bindings = report.bindings().stream().sorted(comparing((Binding row) -> row.declaration().role())
                .thenComparing(row -> row.declaration().id(), INPUTS)).toList();
        originals = report.inventory().facts().stream().sorted(comparing(InventoryFact::handle)).toList();
        pending = report.inventory().pending().stream().sorted(comparing(PendingPublication::effective).reversed()
                .thenComparing(PendingPublication::contract, TYPES).thenComparing(PendingPublication::key, STRINGS)
                .thenComparing(PendingPublication::handle).thenComparing(PendingPublication::origin, STRINGS)).toList();
        conflicts = report.inventory().conflicts().stream().sorted(comparing(Conflict::effective).reversed()
                .thenComparing(Conflict::contract, TYPES).thenComparing(Conflict::key, STRINGS)
                .thenComparing(Conflict::firstOrigin, STRINGS).thenComparing(Conflict::secondOrigin, STRINGS)).toList();
        unverified = report.unverifiedAssignments().stream().sorted(comparing(UnverifiedAssignment::role)).toList();
        problems = report.problems().stream().sorted(comparing(Problem::site)
                .thenComparing(Problem::input, nullsFirst(INPUTS)).thenComparing(Problem::kind)
                .thenComparing(Problem::subject, STRINGS).thenComparing(Problem::reason, STRINGS)).toList();
        Stream.of(sources.stream().map(SourceInput::id), bindings.stream().map(row -> row.declaration().id()),
                        problems.stream().map(Problem::input).filter(Objects::nonNull))
                .flatMap(stream -> stream).map(InputId::occurrence).distinct().sorted(OCCURRENCES)
                .forEach(occurrence -> occurrences.put(occurrence, occurrences.size()));
        bindingCounts = counts(bindings.stream().map(Binding::status));
        sourceCounts = counts(sources.stream().map(SourceInput::status));
    }

    ExitStatus status() {
        return switch (assessment) {
            case SATISFIED -> ExitStatus.SUCCESS;
            case INCOMPLETE -> ExitStatus.INCOMPLETE;
            case PARTIAL -> ExitStatus.PARTIAL;
        };
    }

    String json() throws IOException {
        var buffer = new StringWriter();
        try (var json = JSON.createGenerator(buffer)) {
            // Keep terminal control and format characters escaped without changing decoded identifiers.
            json.setHighestNonEscapedChar(0x7e);
            json.writeStartObject();
            json.writeNumberField("schemaVersion", 1);
            writeScope(json);
            json.writeObjectFieldStart("intrinsicOperations");
            json.writeStringField("mode", "inspection");
            json.writeStringField("models", "completed");
            json.writeStringField("inventory", token(report.inventory().status()));
            json.writeEndObject();
            json.writeObjectFieldStart("declaredSelection");
            json.writeStringField("status", token(assessment));
            json.writeObjectFieldStart("bindings");
            for (var status : Status.values()) json.writeNumberField(token(status), count(bindingCounts, status));
            json.writeEndObject();
            json.writeObjectFieldStart("sourceInputs");
            json.writeNumberField("satisfied", count(sourceCounts, Status.SATISFIED));
            json.writeNumberField("pending", count(sourceCounts, Status.PENDING));
            json.writeEndObject();
            json.writeNumberField("unverifiedAssignments", unverified.size());
            json.writeEndObject();
            json.writeStringField("jointPreparation", token(report.jointPreparation()));
            json.writeStringField("imperativeDemand", token(report.imperativeDemand()));
            json.writeStringField("rendering", token(report.rendering()));
            array(json, "occurrences", occurrences.keySet(), this::writeOccurrence);
            array(json, "sources", sources, this::writeSource);
            array(json, "bindings", bindings, this::writeBinding);
            writeInventory(json);
            array(json, "unverifiedAssignments", unverified, (out, row) -> {
                out.writeStartObject();
                out.writeStringField("role", row.role());
                out.writeStringField("status", token(row.status()));
                writeAssignment(out, row.assignment());
                out.writeEndObject();
            });
            array(json, "problems", problems, this::writeProblem);
            json.writeEndObject();
        }
        return buffer + "\n";
    }

    private void writeScope(JsonGenerator json) throws IOException {
        json.writeObjectFieldStart("scope");
        json.writeStringField("deploymentId", selection.registration().id());
        json.writeStringField("descriptor", selectedPath(selection.descriptor()));
        json.writeStringField("stage", admission.stage());
        json.writeBooleanField("production", selection.stage().getProduction());
        json.writeStringField("policySource", selectedPath(selection.repository().source));
        json.writeStringField("operationsContext", selection.context().id());
        json.writeStringField("operationsProfile", selection.context().profile());
        json.writeStringField("lockMode", token(admission.lockPolicy()));
        if (release != null) writeRelease(json);
        json.writeObjectFieldStart("application");
        writePackage(json, report.application(), admission.application());
        json.writeStringField("modelFile", selectedPath(files.application().toPath()));
        json.writeStringField("defaultsMode", defaultsMode());
        array(json, "scopeLineage", selection.lineage(), (out, scope) -> {
            out.writeStartObject();
            out.writeStringField("id", scope.id());
            out.writeStringField("defaultsFile", defaultsFile(scope));
            out.writeEndObject();
        });
        json.writeEndObject();
        json.writeObjectFieldStart("operations");
        writePackage(json, report.inventory().operations(), admission.operations());
        json.writeStringField("projectSource", selectedPath(selection.projectFile()));
        json.writeStringField("environmentFile", selectedPath(files.operations().environment().toPath()));
        var overlay = files.operations().overlay();
        json.writeStringField("overlayFile", overlay == null ? null : selectedPath(overlay.toPath()));
        json.writeEndObject();
        json.writeEndObject();
    }

    private void writeRelease(JsonGenerator json) throws IOException {
        json.writeObjectFieldStart("release");
        json.writeStringField("id", release.registration().id());
        json.writeStringField("selectedMember", selection.registration().id());
        json.writeStringField("selection", selectedPath(release.registration().selection()));
        json.writeStringField("versionPointer", "/version");
        json.writeStringField("version", release.version());
        json.writeStringField("managedMember", ManagedMember.DECLARATION);
        array(json, "admittedMembers", release.members().keySet().stream().sorted().toList(), JsonGenerator::writeString);
        json.writeEndObject();
    }

    private String defaultsMode() {
        if (selection.lineage().isEmpty()) return "unscoped";
        return selection.defaults().isEmpty() ? "grouping-only" : "active";
    }

    private String defaultsFile(CheckoutScopes.Scope scope) {
        return scope.defaults() == null ? null : selectedPath(selection.checkout().resolve(scope.defaults()));
    }

    private void writePackage(JsonGenerator json, PackageId id, AdmittedPackage admitted) throws IOException {
        json.writeStringField("id", id.id());
        json.writeStringField("version", id.version());
        json.writeStringField("archiveSha256", id.archiveSha256());
        json.writeStringField("descriptorSha256", admitted.descriptorSha256());
        json.writeObjectFieldStart("proof");
        json.writeStringField("source", token(admitted.proof()));
        json.writeStringField("lockPath", lockPath(admitted));
        json.writeEndObject();
    }

    private void writeOccurrence(JsonGenerator json, Occurrence occurrence) throws IOException {
        json.writeStartObject();
        json.writeNumberField("id", occurrences.get(occurrence));
        json.writeStringField("mount", occurrence.mount());
        json.writeStringField("sourceMember", occurrence.sourceMember());
        writeType(json, "sourceType", occurrence.sourceType());
        writeMember(json, "viewJar", occurrence.viewJar());
        json.writeEndObject();
    }

    private void writeInput(JsonGenerator json, InputId input) throws IOException {
        json.writeNumberField("occurrence", occurrences.get(input.occurrence()));
        var declaration = input.declaration();
        json.writeObjectFieldStart("declaration");
        json.writeStringField("owner", declaration.owner());
        json.writeStringField("member", declaration.member());
        json.writeNumberField("argument", declaration.argument());
        json.writeStringField("jarSha256", declaration.jarSha256());
        json.writeEndObject();
    }

    private void writeSource(JsonGenerator json, SourceInput row) throws IOException {
        json.writeStartObject();
        writeInput(json, row.id());
        writeType(json, "type", row.inputType());
        json.writeStringField("status", token(row.status()));
        json.writeStringField("constructionPath", constructionPath(row.origin()));
        json.writeEndObject();
    }

    private void writeBinding(JsonGenerator json, Binding row) throws IOException {
        var declaration = row.declaration();
        json.writeStartObject();
        json.writeStringField("role", declaration.role());
        writeInput(json, declaration.id());
        writeType(json, "contract", declaration.contract());
        json.writeObjectFieldStart("selector");
        json.writeStringField("kind", token(declaration.selector().kind()));
        json.writeStringField("value", declaration.selector().value());
        json.writeEndObject();
        json.writeStringField("evaluatedKey", row.evaluatedKey());
        json.writeStringField("constructionPath", constructionPath(row.sourceOrigin()));
        json.writeStringField("description", declaration.prose());
        json.writeStringField("status", token(row.status()));
        writeAssignment(json, row.assignment());
        var resolution = row.resolution();
        if (resolution == null) {
            json.writeNullField("resolution");
        } else {
            json.writeObjectFieldStart("resolution");
            json.writeStringField("mode", token(resolution.mode()));
            json.writeStringField("handle", resolution.handle());
            json.writeStringField("matchedKey", resolution.matchedKey());
            json.writeStringField("publicationOrigin", origin(resolution.publicationOrigin()));
            array(json, "eligibleAliases", resolution.eligibleAliases().stream().sorted(STRINGS).toList(),
                    JsonGenerator::writeString);
            json.writeEndObject();
        }
        json.writeEndObject();
    }

    private static void writeAssignment(JsonGenerator json, Assignment assignment) throws IOException {
        if (assignment == null) {
            json.writeNullField("assignment");
        } else {
            json.writeObjectFieldStart("assignment");
            json.writeStringField("handle", assignment.handle());
            json.writeStringField("origin", relativeOriginPath(assignment.origin()));
            json.writeStringField("member", pointer(assignment.member()));
            json.writeEndObject();
        }
    }

    private void writeInventory(JsonGenerator json) throws IOException {
        json.writeObjectFieldStart("inventory");
        json.writeBooleanField("visibilityPending", report.inventory().visibilityPending());
        array(json, "originals", originals, OperationsInspectionReport::writeOriginal);
        array(json, "pending", pending, (out, row) -> {
            out.writeStartObject();
            out.writeStringField("handle", row.handle());
            writeType(out, "contract", row.contract());
            out.writeStringField("key", row.key());
            out.writeStringField("origin", origin(row.origin()));
            out.writeBooleanField("effective", row.effective());
            out.writeEndObject();
        });
        array(json, "conflicts", conflicts, (out, row) -> {
            out.writeStartObject();
            writeType(out, "contract", row.contract());
            out.writeStringField("key", row.key());
            out.writeStringField("firstOrigin", origin(row.firstOrigin()));
            out.writeStringField("secondOrigin", origin(row.secondOrigin()));
            out.writeBooleanField("effective", row.effective());
            out.writeEndObject();
        });
        json.writeEndObject();
    }

    private static void writeOriginal(JsonGenerator json, InventoryFact row) throws IOException {
        json.writeStartObject();
        json.writeStringField("handle", row.handle());
        json.writeStringField("origin", origin(row.origin()));
        json.writeStringField("replacedOrigin", origin(row.replacedOrigin()));
        json.writeStringField("replacementDeclaration", origin(row.replacementDeclaration()));
        json.writeStringField("description", row.description());
        writeType(json, "concreteType", row.concreteType());
        array(json, "contracts", row.contracts().stream().sorted(TYPES).toList(), OperationsInspectionReport::writeType);
        array(json, "aliases", row.aliases().stream().sorted(ALIASES).toList(), (out, alias) -> {
            out.writeStartObject();
            writeType(out, "contract", alias.contract());
            out.writeStringField("key", alias.key());
            out.writeStringField("origin", origin(alias.publicationOrigin()));
            out.writeEndObject();
        });
        json.writeEndObject();
    }

    private void writeProblem(JsonGenerator json, Problem row) throws IOException {
        json.writeStartObject();
        json.writeStringField("site", token(row.site()));
        json.writeStringField("code", token(row.kind()));
        json.writeStringField("subject", row.subject());
        json.writeStringField("advice", row.reason());
        if (row.input() == null) {
            json.writeNullField("input");
        } else {
            json.writeObjectFieldStart("input");
            writeInput(json, row.input());
            json.writeEndObject();
        }
        json.writeEndObject();
    }

    private static void writeType(JsonGenerator json, String field, Type type) throws IOException {
        json.writeFieldName(field);
        writeType(json, type);
    }

    private static void writeType(JsonGenerator json, Type type) throws IOException {
        json.writeStartObject();
        json.writeStringField("name", type.name());
        writeMember(json, "member", type.member());
        json.writeEndObject();
    }

    private static void writeMember(JsonGenerator json, String field, Member member) throws IOException {
        if (member == null) {
            json.writeNullField(field);
        } else {
            json.writeObjectFieldStart(field);
            json.writeStringField("path", member.path());
            json.writeStringField("sha256", member.sha256());
            json.writeEndObject();
        }
    }

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(JsonGenerator json, T row) throws IOException;
    }

    private static <T> void array(JsonGenerator json, String name, Iterable<T> rows, RowWriter<T> writer) throws IOException {
        json.writeArrayFieldStart(name);
        for (T row : rows) writer.write(json, row);
        json.writeEndArray();
    }

    String text() {
        var out = new StringBuilder();
        var application = report.application();
        var operator = report.inventory().operations();
        out.append(selection.registration().id()).append(" operations inspection   ")
                .append(humanIdentity(application.id())).append('@').append(humanIdentity(application.version()))
                .append("   stage ").append(admission.stage()).append('\n');
        out.append("Operations ").append(selection.context().id()).append("   ")
                .append(humanIdentity(operator.id())).append('@').append(humanIdentity(operator.version()))
                .append("   ").append(display(selectedPath(selection.projectFile())))
                .append(" · ").append(display(selectedPath(files.operations().environment().toPath()))).append('\n');
        out.append("Package proof (").append(token(admission.lockPolicy())).append(" locks)  Application: ")
                .append(textProof(admission.application())).append(" · Operations: ").append(textProof(admission.operations())).append('\n');
        if (release != null) {
            out.append("Release ").append(humanIdentity(release.registration().id()))
                    .append(" · admitted ").append(release.members().size()).append(" members\n");
            out.append("Application.version = ").append(humanIdentity(release.version()))
                    .append(" ← ").append(display(selectedPath(release.registration().selection())))
                    .append("#/version\n");
        }
        if (!selection.lineage().isEmpty()) {
            String lineage = selection.lineage().stream().map(scope -> {
                String defaults = defaultsFile(scope);
                return humanIdentity(scope.id()) + (defaults == null ? "" : " (" + display(defaults) + ")");
            }).collect(Collectors.joining(" → "));
            out.append("Application scope  ").append(defaultsMode()).append(" · ").append(lineage).append('\n');
        }
        out.append("Intrinsic Operations inspection  Models completed, inventory ")
                .append(token(report.inventory().status())).append('\n');
        out.append("Declared scope  ").append(token(assessment))
                .append(" · ").append(count(bindingCounts, Status.SATISFIED)).append('/').append(bindings.size()).append(" mounted roles")
                .append(" · ").append(count(sourceCounts, Status.SATISFIED)).append('/').append(sources.size()).append(" Model inputs")
                .append(" · ").append(unverified.size()).append(" unverified assignments\n");
        bindings.forEach(row -> textBinding(out, row));
        for (var row : sources) {
            if (row.status() == Status.SATISFIED) continue;
            var occurrence = row.id().occurrence();
            out.append("  ").append(token(row.status())).append("  ").append(mounted(occurrence))
                    .append("  required ").append(row.inputType().name()).append(" Model input · ")
                    .append(display(selectedPath(files.application().toPath()))).append('\n');
        }
        for (var row : unverified) {
            out.append("  unverified  ").append(humanIdentity(row.role())).append(" → ").append(humanIdentity(row.assignment().handle()));
            appendEvidence(out, humanIdentity(relativeOriginPath(row.assignment().origin())));
            appendEvidence(out, humanIdentity(pointer(row.assignment().member())));
            out.append('\n');
        }
        out.append("Inventory  ").append(originals.size()).append(" originals · ")
                .append(originals.stream().mapToInt(row -> row.aliases().size()).sum()).append(" alias advertisements · ")
                .append(pending.size()).append(" pending publications\n");
        for (var row : originals) {
            out.append("  ").append(humanIdentity(row.handle()));
            for (var alias : row.aliases().stream().sorted(ALIASES).toList())
                appendEvidence(out, alias.key() + " (" + alias.contract().name() + ")");
            appendEvidence(out, humanIdentity(origin(row.origin())));
            String replaced = origin(row.replacedOrigin());
            if (replaced != null) appendEvidence(out, "replaces " + humanIdentity(replaced));
            appendEvidence(out, humanIdentity(origin(row.replacementDeclaration())));
            if (row.description() != null) appendEvidence(out, "“" + row.description() + "”");
            out.append('\n');
        }
        if (report.inventory().visibilityPending()) out.append("  pending inventory visibility\n");
        for (var row : pending) {
            out.append("  pending publication ").append(humanIdentity(row.handle())).append(' ').append(row.contract().name())
                    .append(scopeSuffix(row.effective()));
            appendEvidence(out, row.key());
            appendEvidence(out, humanIdentity(origin(row.origin())));
            out.append('\n');
        }
        for (var row : conflicts) {
            out.append("  conflict ").append(row.contract().name()).append(' ').append(row.key())
                    .append(scopeSuffix(row.effective()));
            appendEvidence(out, humanIdentity(origin(row.firstOrigin())));
            appendEvidence(out, humanIdentity(origin(row.secondOrigin())));
            out.append('\n');
        }
        for (var row : problems) {
            out.append("  ").append(token(row.kind()));
            if (row.input() != null) appendEvidence(out, mounted(row.input().occurrence()));
            appendEvidence(out, row.subject());
            appendEvidence(out, row.reason());
            out.append('\n');
        }
        out.append("Joint preparation and checks  ").append(token(report.jointPreparation())).append('\n');
        out.append("Imperative demand  ").append(token(report.imperativeDemand())).append('\n');
        out.append("Rendering  ").append(token(report.rendering())).append('\n');
        return out.toString();
    }

    private void textBinding(StringBuilder out, Binding row) {
        var declaration = row.declaration();
        out.append("  ").append(token(row.status())).append("  ").append(humanIdentity(declaration.role()))
                .append("  ").append(declaration.contract().name()).append('\n');
        out.append("    ").append(display(selectedPath(files.application().toPath())));
        if (row.assignment() == null) {
            var selector = declaration.selector();
            if (selector.kind() == SelectorKind.MODEL_PROPERTY) {
                String source = declaration.id().occurrence().sourceMember();
                appendEvidence(out, (source == null ? "" : source + ".") + selector.value()
                        + (row.evaluatedKey() == null ? " is unevaluated" : " = " + row.evaluatedKey()));
            } else {
                appendEvidence(out, selector.value());
            }
            if (row.resolution() != null) out.append(" → ").append(humanIdentity(row.resolution().handle()));
        } else {
            out.append(" · assigned → ").append(humanIdentity(row.assignment().handle()));
            appendEvidence(out, humanIdentity(relativeOriginPath(row.assignment().origin())));
            appendEvidence(out, humanIdentity(pointer(row.assignment().member())));
        }
        if (declaration.prose() != null) appendEvidence(out, "“" + declaration.prose() + "”");
        out.append('\n');
    }

    private String textProof(AdmittedPackage admitted) {
        return switch (admitted.proof()) {
            case VERIFIED_LOCK -> "verified lock " + display(lockPath(admitted));
            case VERIFIED_LOCAL_SELECTION -> "verified local selection";
        };
    }

    private static String scopeSuffix(boolean effective) {
        return effective ? "" : " (shared only)";
    }

    private static String mounted(Occurrence occurrence) {
        return occurrence.mount() == null ? "root" : humanIdentity(occurrence.mount());
    }

    private static String display(String value) {
        return value == null ? "(unavailable)" : humanIdentity(value);
    }

    private static void appendEvidence(StringBuilder out, String value) {
        if (value != null) out.append(" · ").append(value);
    }

    private static String humanIdentity(String value) {
        if (value == null) return null;
        String visible = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "�");
        int length = visible.codePointCount(0, visible.length());
        if (length <= 120) return visible;
        return visible.substring(0, visible.offsetByCodePoints(0, 88)) + "…"
                + visible.substring(visible.offsetByCodePoints(0, length - 31));
    }

    private static Map<Status, Long> counts(Stream<Status> statuses) {
        var counts = new EnumMap<Status, Long>(Status.class);
        statuses.forEach(status -> counts.merge(status, 1L, Long::sum));
        return counts;
    }

    private static long count(Map<Status, Long> counts, Status status) {
        return counts.getOrDefault(status, 0L);
    }

    private static String token(Enum<?> state) {
        return state.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private String selectedPath(Path path) {
        if (path == null) return null;
        Path absolute = path.toAbsolutePath().normalize();
        if (!absolute.startsWith(selection.checkout())) return null;
        return selection.checkout().relativize(absolute).toString().replace(java.io.File.separatorChar, '/');
    }

    private static String lockPath(AdmittedPackage admitted) {
        Path lock = admitted.lock();
        return lock == null ? null : lock.toString().replace(java.io.File.separatorChar, '/');
    }

    private static String origin(String value) {
        if (safe(value) == null) return null;
        int marker = value.indexOf("#/");
        if (marker < 0 || relativeOriginPath(value.substring(0, marker)) == null) return null;
        return value;
    }

    private static String relativeOriginPath(String path) {
        if (safe(path) == null || path.startsWith("/") || path.contains("\\")
                || path.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) return null;
        for (String segment : path.split("/", -1)) if (segment.isEmpty() || segment.equals("..") || segment.equals(".")) return null;
        return path;
    }

    private static String pointer(String value) {
        return value != null && value.startsWith("/") ? safe(value) : null;
    }

    private static String constructionPath(String value) {
        // KlumAST qualifiers such as :file(...) can embed absolute sources.
        if (safe(value) == null || !value.startsWith("$/") || value.contains(":")
                || value.contains("\\") || value.contains("//")) return null;
        return value;
    }

    private static String safe(String value) {
        if (value == null || value.isBlank()) return null;
        return value.codePoints().anyMatch(code -> Character.isISOControl(code)
                || Character.getType(code) == Character.FORMAT
                || Character.getType(code) == Character.LINE_SEPARATOR
                || Character.getType(code) == Character.PARAGRAPH_SEPARATOR) ? null : value;
    }
}
