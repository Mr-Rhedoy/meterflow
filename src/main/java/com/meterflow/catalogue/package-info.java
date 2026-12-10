/**
 * Catalogue: plans (immutable, versioned), their charges, and tax rules. The pricing engine in the
 * {@code pricing} named interface turns a plan version's JSON definition into a tree of charges.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Catalogue")
package com.meterflow.catalogue;
