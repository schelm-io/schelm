// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.packaging.PackagePromoter;
import com.fasterxml.jackson.core.JsonFactory;
import java.io.StringWriter;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Bound producer service; invocation Models contain only declarative inputs. */
public final class PromotionService {
    public void execute(String source, String version, String output, PrintWriter out) throws Exception {
        PackagePromoter.Result result;
        try { result = new PackagePromoter().promote(Path.of(source), version, Path.of(output)); }
        catch (java.util.concurrent.CancellationException interrupted) { throw interrupted; }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.PROMOTION, failure); }
        Map<String, String> report = new LinkedHashMap<>();
        report.put("kind", result.kind()); report.put("id", result.id()); report.put("version", result.version());
        report.put("archive", result.archive().toString()); report.put("sha256", result.sha256());
        StringWriter buffer = new StringWriter();
        try (var json = new JsonFactory().createGenerator(buffer)) {
            json.writeStartObject();
            for (var field : report.entrySet()) json.writeStringField(field.getKey(), field.getValue());
            json.writeEndObject();
        }
        out.println(buffer);
    }
}
