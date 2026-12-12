package org.hammer.audio.workflow.execution;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.hammer.audio.ProductionArchitectureClasses;
import org.junit.jupiter.api.Test;

/** Architecture fitness checks for the run core and its HTTP adapter. */
class WorkflowRunArchitectureTest {

  @Test
  void runCoreDoesNotDependOnFrameworkDspOrStorageImplementations() {
    noClasses()
        .that()
        .resideInAPackage("org.hammer.audio.workflow.execution")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..",
            "org.eclipse.jgit..",
            "org.hibernate..",
            "javax.swing..",
            "java.awt..",
            "org.hammer.audio.dsp..",
            "org.hammer.audio.infrastructure..")
        .check(ProductionArchitectureClasses.all());
  }

  @Test
  void runHttpAdapterDoesNotDependOnJgitHibernateOrInfrastructureAdapters() {
    noClasses()
        .that()
        .resideInAPackage("org.hammer.audio.workflow.execution.http..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.eclipse.jgit..", "org.hibernate..", "org.hammer.audio.infrastructure..")
        .check(ProductionArchitectureClasses.all());
  }
}
