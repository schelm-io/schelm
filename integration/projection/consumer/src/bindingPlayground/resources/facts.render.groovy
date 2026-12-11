// SPDX-License-Identifier: Apache-2.0
import bindingplayground.Endpoint
import io.schelm.renderscript.Provides

events << 'facts:body'
@Provides('playground/fallback') Endpoint secondary = fallback
@Provides Endpoint main = primary
