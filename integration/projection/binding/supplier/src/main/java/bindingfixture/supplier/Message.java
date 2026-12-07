// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier;

public record Message(String text) {
    public String getLabel() { return text; }
}
