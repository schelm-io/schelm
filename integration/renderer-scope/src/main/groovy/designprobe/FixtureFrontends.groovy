// SPDX-License-Identifier: Apache-2.0
package designprobe

import groovy.json.JsonOutput
import groovy.text.SimpleTemplateEngine
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.comments.CommentLine
import org.yaml.snakeyaml.comments.CommentType
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.SequenceNode

/** Two fixed fixture adapters. No parser for the proposed structural language. */
final class FixtureFrontends {
    static Map document(Map r) {
        Map spec = [image: r.image, timeout: r.timeout, production: r.production]
        if (r.production) {
            spec.mode = 'managed'
            if (r.topics.size() >= 5) spec.approval = 'platform'
            else spec.approval = 'application'
        } else {
            spec.mode = 'preview'
        }
        spec.putAll(r.features)
        spec.topics = r.topics
        spec.routes = [service: [[name: 'http', headers: ['x.env': r.environment]]]]
        [apiVersion: 'examples.schelm/v1', kind: 'RenderReport', metadata: [name: r.name, labels: r.labels], spec: spec]
    }

    static String structured(Result result) {
        ReportContract.validate(result)
        DumperOptions options = new DumperOptions()
        options.defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
        options.processComments = true
        options.explicitStart = true
        Yaml yaml = new Yaml(options)
        MappingNode root = (MappingNode) yaml.represent(document(result.data))
        root.blockComments = [comment(result.comments['/'].before, CommentType.BLOCK)]
        MappingNode spec = (MappingNode) child(root, 'spec')
        SequenceNode topics = (SequenceNode) child(spec, 'topics')
        topics.value.eachWithIndex { MappingNode topic, int index ->
            topic.blockComments = [comment(result.comments["/topics/$index"].before, CommentType.BLOCK)]
            child(topic, 'partitions').inLineComments = [comment(result.comments["/topics/$index/partitions"].inline, CommentType.IN_LINE)]
        }
        StringWriter out = new StringWriter()
        yaml.serialize(root, out)
        out.toString()
    }

    static String text(Result result, File template) {
        ReportContract.validate(result)
        // This fixture's nested values use JSON flow notation, which is also valid YAML.
        // It intentionally has no dependency on the structured adapter/document method.
        new SimpleTemplateEngine().createTemplate(template).make([
            r: result.data, comments: result.comments,
            json: { value -> JsonOutput.toJson(value) }
        ]).toString()
    }

    private static Node child(MappingNode map, String key) {
        map.value.find { it.keyNode.value == key }.valueNode
    }

    private static CommentLine comment(String text, CommentType type) {
        new CommentLine(null, null, " $text".toString(), type)
    }
}
