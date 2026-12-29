// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

/** Engine-owned details from selected source and input admission. */
public final class PreparationInputFailure extends IllegalArgumentException {
    public enum Site { SOURCE, INPUT }

    private final Site site;
    private final String member;
    private final String advice;

    PreparationInputFailure(Site site, String member, String advice) {
        super("Preparation " + site.name().toLowerCase(java.util.Locale.ROOT) + " '" + member + "': " + advice);
        this.site = site;
        this.member = member;
        this.advice = advice;
    }

    public Site site() { return site; }
    public String member() { return member; }
    public String advice() { return advice; }
}
