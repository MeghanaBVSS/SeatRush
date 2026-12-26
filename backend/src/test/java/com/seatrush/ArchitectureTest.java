package com.seatrush;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Keeps the monolith modular: modules may depend on each other in one direction only. */
@AnalyzeClasses(packages = "com.seatrush", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
    @ArchTest
    static final ArchRule modulesHaveNoCycles = slices().matching("com.seatrush.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule bookingsDoNotKnowPayments = noClasses().that().resideInAPackage("..bookings..")
            .should().dependOnClassesThat().resideInAPackage("..payments..");

    @ArchTest
    static final ArchRule onlyTheStripeAdapterKnowsStripe = noClasses().that().haveNameNotMatching(".*StripePaymentProvider.*")
            .should().dependOnClassesThat().resideInAPackage("com.stripe..");

    @ArchTest
    static final ArchRule commonDependsOnNoModule = noClasses().that().resideInAPackage("..common..")
            .should().dependOnClassesThat().resideInAnyPackage("com.seatrush.auth..", "com.seatrush.events..", "com.seatrush.inventory..",
                    "com.seatrush.reservations..", "com.seatrush.bookings..", "com.seatrush.payments..", "com.seatrush.waitingroom..", "com.seatrush.messaging..");
}
