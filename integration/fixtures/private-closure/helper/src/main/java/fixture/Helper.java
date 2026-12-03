// SPDX-License-Identifier: Apache-2.0
package fixture;
public final class Helper implements Service {
    public static String suffix(String self) { return "helper:" + self; }
    public static String privateValue() { return "ordinary private dependency"; }
    public String value() { return "helper-service"; }
}
