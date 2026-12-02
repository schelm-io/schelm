# ${comments['/'].before}
---
apiVersion: examples.schelm/v1
kind: RenderReport
metadata:
  name: ${json(r.name)}
  labels: ${json(r.labels)}
spec:
  image: ${json(r.image)}
  timeout: ${json(r.timeout)}
  production: ${json(r.production)}
<% if (r.production) { %>  mode: managed
  approval: ${json(r.topics.size() >= 5 ? 'platform' : 'application')}
<% } else { %>  mode: preview
<% } %><% r.features.each { key, value -> %>  ${key}: ${json(value)}
<% } %><% if (r.topics.isEmpty()) { %>  topics: []
<% } else { %>  topics:
<% r.topics.eachWithIndex { topic, index -> %>    # ${comments['/topics/' + index].before}
    - key: ${json(topic.key)}
      name: ${json(topic.name)}
      partitions: ${json(topic.partitions)} # ${comments['/topics/' + index + '/partitions'].inline}
<% } } %>  routes:
    service:
      - name: http
        headers:
          x.env: ${json(r.environment)}
