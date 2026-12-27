// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli;

/** A command's override of a CLI convention. */
public enum CliSetting {
    /** Use the parent command's effective convention. */
    INHERIT,
    /** Enable the convention in this command. */
    ENABLED,
    /** Disable the convention in this command. */
    DISABLED
}
