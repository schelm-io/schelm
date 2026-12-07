# KlumWrap source attribution

Upstream is [klum-dsl/klum-wrap](https://github.com/klum-dsl/klum-wrap) at
`6a8039b21f8f162d8b396cd2b6dedf0003ec9842`. Copyright (c) 2015–2017
Stephan Pauxberger. The complete upstream MIT notice is in [LICENSE](LICENSE).

The compiler adapter adapts `delegateToDelegate` and `removeDelegatedSetters`
from `klum-wrap-ast/src/main/java/com/blackbuild/klum/wrap/ast/KlumWrapTransformation.java`.
It invokes Groovy's native transform on a typed lookup method instead of a
captured field and removes setters made by that invocation. Member selection,
collision checks and contextual failures are additional changes. The compiler binary and sources JARs carry this provenance and the MIT notice.

The `integration/projection/consumer/third-party/klum-wrap` regression adapts the typed
constructor, final-field and setter-rejection checks in
`klum-wrap-ast/src/test/groovy/com/blackbuild/klum/wrap/WrapSpec.groovy`.
The original method-forwarding and nested wrapping tests informed the shared
fixture. The test uses the finished projection artifacts and Groovy 5.1.3.
The consumer binary and sources JARs also carry this provenance and the notice.
