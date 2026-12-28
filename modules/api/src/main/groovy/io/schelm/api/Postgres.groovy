// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Semantic access requirement for a database.
 * It identifies the application role without exposing credentials or grants.
 */
@DSL
abstract class DatabaseAccess {}

/** Database access used for schema creation and migration. */
@DSL
class DdlAccess extends DatabaseAccess {}

/** Database access used by the running application for ordinary data access. */
@DSL
class DmlAccess extends DatabaseAccess {}

/**
 * PostgreSQL persistence Domain. Concrete application schemas declare their
 * specifically named access requirements as fields.
 */
@DSL
abstract class Postgres extends Domain {}
