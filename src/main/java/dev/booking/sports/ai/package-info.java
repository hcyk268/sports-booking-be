/** AI assistance, prompt policy and model integration. */
@org.springframework.modulith.ApplicationModule(
        displayName = "AI",
        allowedDependencies = { "shared", "identity :: api", "court :: api", "booking :: api", "payment :: api" })
package dev.booking.sports.ai;
