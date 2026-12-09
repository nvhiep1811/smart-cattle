package com.smartcattle.core_service.integration.subscription;

final class FormulaPlanAdminFixture {
    static final int STANDARD_STARTING_PRICE = 1_240_000;
    static final String STANDARD_FORMULA = """
            {"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"stepCows":50,
             "staffBase":3,"staffPerStep":1,"farms":3,"scanOn":true,"scanBase":0,"scanPerCow":1.5,
             "botOn":true,"botBase":0,"botPerCow":1,"fcrReport":true,"lotProfit":true}
            """;
    static final String STANDARD_POLICY = """
            {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT"],
             "limits":{"activeCattle":50,"workerSeats":4,"farms":3,"aiAgentMonthly":50,"aiVisionMonthly":75}}
            """;

    private FormulaPlanAdminFixture() {}
}
