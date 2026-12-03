// SPDX-License-Identifier: Apache-2.0
package fixture;
public final class Root implements Service {
    public static String banner(String self) { return "root:" + self; }
    public static String render() { return Helper.privateValue(); }
    public String value() { return "root-service"; }
}
