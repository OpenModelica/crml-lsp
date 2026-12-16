package org.openmodelica.crml.lsp;

/** CRML texts that tests of several features use. */
public final class Samples {
    /** The SRI example of the CRML publication, with FORM_L as the dependency. */
    public static final String SRI = String.join("\n",
        "model SRI is FORM_L union {",
        "  Boolean normal_operation is external;",
        "  Real T is external;",
        "  // Req. 1: During normal operation, the system must maintain a temperature between 16°C to 30°C.",
        "  Boolean T_in_range is ((T >= 16) and (T <= 30));",
        "  Boolean req1 is ('during' normal_operation) 'ensure' T_in_range;",
        "",
        "  class Req_speed is {",
        "    Real v is external;",
        "    //Req. 3: To limit erosion and corrosion, the fluid velocity in the heat exchangers shall not exceed 6 m/s.",
        "    Boolean req3 is ('during' true) 'ensure' (v > 6.0);",
        "  };", // the publication listing has no ';' here, which the grammar requires
        "};");

    /** A model with an external variable, using the bundled ETL. */
    public static final String SPEED = String.join("\n",
        "model Speed is ETL union {",
        "  Real v is external;",
        "  Boolean fast is v > 6.0;",
        "  Boolean c is fast 'implies' (v > 8.0);",
        "};");

    /** A model with classes, members, an object and paths through them. */
    public static final String MEMBERS = String.join("\n",
        "model Members is {",
        "  class Valve is {",
        "    Boolean open is external;",
        "  };",
        "  class Pump is {",
        "    Boolean cav is external;",
        "    Valve inlet;",
        "  };",
        "  Pump p1 is new Pump (cav is false);",
        "  Boolean r is p1.inlet.open;",
        "  // Pressures, in pascals.",
        "  type Pressure is Quantity (SIUnit = \"Pa\");",
        "};");

    private Samples() {
    }
}
