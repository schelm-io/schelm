// SPDX-License-Identifier: Apache-2.0
package io.schelm.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.ObjectCodec;
import com.fasterxml.jackson.core.io.IOContext;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.CollectionStartEvent;
import org.yaml.snakeyaml.events.Event;
import org.yaml.snakeyaml.events.NodeEvent;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.nodes.NodeId;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Package-private YAML/JSON codec for structured files; no Schema admission or target-type conversion. */
final class StructuredFileReader {
    // Match Jackson's existing numeric text budget, also bounding exponent expansion.
    private static final int MAX_NUMBER_LENGTH = 1000;
    private static final int MAX_SCALE = 1000;
    private static final YAMLFactory YAML = new ModelFactory();
    private static final JsonFactory JSON = JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNumberLength(MAX_NUMBER_LENGTH).build())
            .enable(com.fasterxml.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private StructuredFileReader() { }

    static Map<String, Object> read(File source, boolean json) {
        try {
            return read(source.toPath(), source.getAbsolutePath(), json);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot read " + (json ? "JSON" : "YAML") + " input '" + safe(source.getAbsolutePath()) + "'");
        }
    }

    static Map<String, Object> read(Path source, String sourceName, boolean json) throws IOException {
        try (Reader input = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            return read(input, java.util.Objects.requireNonNull(sourceName, "source name"), json);
        }
    }

    static Map<String, Object> read(InputStream source, String sourceName) throws IOException {
        return read(new InputStreamReader(source, StandardCharsets.UTF_8.newDecoder()), sourceName, false);
    }

    static Map<String, Object> read(String text, String sourceName, boolean json) {
        // Diagnostic identity is opaque: never resolve it as a filesystem path.
        try (Reader input = new StringReader(text)) {
            return read(input, java.util.Objects.requireNonNull(sourceName, "source name"), json);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot read structured input '" + safe(sourceName) + "'");
        }
    }

    private static Map<String, Object> read(Reader input, String source, boolean json) throws IOException {
        String format = json ? "JSON" : "YAML";
        try (JsonParser parser = (json ? JSON : YAML).createParser(input)) {
            try {
                if (next(source, parser) != JsonToken.START_OBJECT) {
                    throw invalid(source, parser, "expected a " + format + " mapping at the input root");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> result = (Map<String, Object>) value(source, parser);
                if (next(source, parser) != null) {
                    throw invalid(source, parser, "expected one " + format + " mapping");
                }
                return result;
            } catch (JsonProcessingException failure) {
                // Parser exceptions can include input values, snippets and arbitrary control characters.
                // Keep location/context, but never expose their message or retain that unsafe cause.
                throw invalid(source, parser, "invalid " + format + " syntax, duplicate key or numeric value");
            }
        }
    }

    private static Object value(String source, JsonParser parser) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.START_OBJECT) {
            Map<String, Object> result = new LinkedHashMap<>();
            while (next(source, parser) != JsonToken.END_OBJECT) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) {
                    throw invalid(source, parser, "expected a mapping member");
                }
                String name = parser.currentName();
                next(source, parser);
                result.put(name, value(source, parser));
            }
            return result;
        }
        if (token == JsonToken.START_ARRAY) {
            var result = new ArrayList<>();
            while (next(source, parser) != JsonToken.END_ARRAY) result.add(value(source, parser));
            return result;
        }
        if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
            // Check original text too: cleaned underscores/radix prefixes must not bypass the budget.
            if (parser.getTextLength() > MAX_NUMBER_LENGTH) {
                throw invalid(source, parser, "numeric literal exceeds 1000 characters");
            }
            if (token == JsonToken.VALUE_NUMBER_INT) {
                BigInteger integer = parser.getBigIntegerValue();
                if (integer.bitLength() < 32) return integer.intValueExact();
                if (integer.bitLength() < 64) return integer.longValueExact();
                return integer;
            }
            // Request BigDecimal first: getNumberValue/getDoubleValue would round the literal.
            BigDecimal decimal = parser.getDecimalValue();
            if (Math.abs((long) decimal.scale()) > MAX_SCALE) {
                throw invalid(source, parser, "decimal scale must be between -1000 and 1000");
            }
            return decimal;
        }
        if (token == JsonToken.VALUE_STRING) return parser.getText();
        if (token == JsonToken.VALUE_TRUE) return true;
        if (token == JsonToken.VALUE_FALSE) return false;
        if (token == JsonToken.VALUE_NULL) return null;
        // Preserve the previous Model loader's binary-scalar result (canonical Base64 String).
        if (token == JsonToken.VALUE_EMBEDDED_OBJECT && parser.getEmbeddedObject() instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        throw invalid(source, parser, "unsupported structured value");
    }

    private static JsonToken next(String source, JsonParser parser) throws IOException {
        JsonToken token = parser.nextToken();
        if (parser instanceof ModelParser yaml) yaml.checkConstruct(source, token);
        return token;
    }

    /** Keep the native events that Jackson otherwise flattens into Strings/field names. */
    private static final class ModelFactory extends YAMLFactory {
        ModelFactory() {
            super(YAMLFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNumberLength(MAX_NUMBER_LENGTH).build())
                    .enable(com.fasterxml.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION));
        }

        @Override
        protected YAMLParser _createParser(Reader input, IOContext context) {
            return new ModelParser(context, _parserFeatures, _yamlParserFeatures, _loaderOptions, _objectCodec, input);
        }
    }

    /** A guard on the existing parser, not a second decoder or reference/merge implementation. */
    private static final class ModelParser extends YAMLParser {
        private static final Set<String> SCALAR_TAGS = Set.of(Tag.STR.getValue(), Tag.INT.getValue(),
                Tag.FLOAT.getValue(), Tag.BOOL.getValue(), Tag.NULL.getValue(), Tag.BINARY.getValue(), Tag.TIMESTAMP.getValue());

        ModelParser(IOContext context, int features, int yamlFeatures, LoaderOptions options, ObjectCodec codec, Reader input) {
            super(context, features, yamlFeatures, options, codec, input);
        }

        @Override
        protected Event getEvent() throws IOException {
            try {
                return super.getEvent();
            } catch (YAMLException failure) {
                // SnakeYAML wraps Reader failures. Preserve source access before Jackson turns it into syntax advice.
                if (failure.getCause() instanceof IOException io && !(io instanceof CharacterCodingException)) throw io;
                throw failure;
            }
        }

        void checkConstruct(String source, JsonToken token) {
            if (token == null) return;
            if (isCurrentAlias() || (_lastEvent instanceof NodeEvent node && node.getAnchor() != null)) {
                throw invalid(source, this, "YAML anchors and aliases are not supported in Models");
            }
            if (_lastEvent instanceof ScalarEvent scalar) {
                String tag = scalar.getTag();
                if (token == JsonToken.FIELD_NAME) {
                    String keyTag = tag == null ? _yamlResolver.resolve(NodeId.scalar, scalar.getValue(),
                            scalar.getImplicit().canOmitTagInPlainScalar()).getValue() : tag;
                    if (Tag.MERGE.getValue().equals(keyTag)) {
                        throw invalid(source, this, "YAML merge keys are not supported in Models");
                    }
                    if (!Tag.STR.getValue().equals(keyTag)) {
                        throw invalid(source, this, "Model mapping keys must be Strings; quote non-String scalar keys");
                    }
                } else if (tag != null && (!SCALAR_TAGS.contains(tag) || !matches(tag, token))) {
                    throw invalid(source, this, "unsupported or mismatched explicit YAML scalar tag");
                } else if (Tag.NULL.getValue().equals(tag) && !Tag.NULL.equals(_yamlResolver.resolve(
                        NodeId.scalar, scalar.getValue(), true))) {
                    // Jackson accepts any !!null text as null; do not silently discard authored text.
                    throw invalid(source, this, "invalid explicitly tagged YAML null");
                }
            } else if (_lastEvent instanceof CollectionStartEvent collection && collection.getTag() != null) {
                String expected = token == JsonToken.START_OBJECT ? Tag.MAP.getValue() : Tag.SEQ.getValue();
                if (!expected.equals(collection.getTag())) {
                    throw invalid(source, this, "unsupported or mismatched explicit YAML collection tag");
                }
            }
        }

        private static boolean matches(String tag, JsonToken token) {
            if (Tag.INT.getValue().equals(tag)) return token == JsonToken.VALUE_NUMBER_INT;
            if (Tag.FLOAT.getValue().equals(tag)) return token == JsonToken.VALUE_NUMBER_FLOAT;
            if (Tag.BOOL.getValue().equals(tag)) return token == JsonToken.VALUE_TRUE || token == JsonToken.VALUE_FALSE;
            if (Tag.NULL.getValue().equals(tag)) return token == JsonToken.VALUE_NULL;
            if (Tag.BINARY.getValue().equals(tag)) return token == JsonToken.VALUE_EMBEDDED_OBJECT;
            return token == JsonToken.VALUE_STRING;
        }
    }

    private static IllegalArgumentException invalid(String source, JsonParser parser, String reason) {
        String path = parser.getParsingContext().pathAsPointer().toString();
        var location = parser.currentLocation();
        // The CLI descriptor projector consumes structured Jackson location facts. Retain those
        // through a clean exception, without its original source reference, message or cause.
        var safeLocation = new JsonLocation(null, -1L, -1L, location.getLineNr(), location.getColumnNr());
        return new StructuredInputProblem(safe(source) + "#" + safe(path)
                + " (line " + location.getLineNr() + ", column " + location.getColumnNr() + "): " + reason,
                source, path, location.getLineNr(), location.getColumnNr(),
                new JsonParseException(null, reason, safeLocation));
    }

    private static String safe(String text) {
        StringBuilder result = new StringBuilder();
        text.codePoints().forEach(c -> {
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                    || c == 0x2028 || c == 0x2029) result.append(String.format("\\u%04x", c));
            else result.appendCodePoint(c);
        });
        return result.toString();
    }
}
