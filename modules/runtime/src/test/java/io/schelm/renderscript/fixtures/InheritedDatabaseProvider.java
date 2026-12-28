// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures;

import io.schelm.renderscript.Provides;
import io.schelm.renderscript.fixtures.DatabaseProvider.DatabaseDetails;

public interface InheritedDatabaseProvider extends DatabaseProviderDeclaration {}

interface DatabaseProviderDeclaration {
    @Provides("example/inherited-database") DatabaseDetails getDatabaseDetails();
}
