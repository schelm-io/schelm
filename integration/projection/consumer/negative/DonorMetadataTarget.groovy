// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.CopyToDonorParameter
import io.schelm.projection.Donor
import io.schelm.projection.Projection

import java.lang.annotation.*

@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
@interface FieldOnly {}

@Projection
class DonorMetadataTarget {
    @Donor @FieldOnly Resolved resolved
}
