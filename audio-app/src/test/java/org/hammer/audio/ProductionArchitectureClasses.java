package org.hammer.audio;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * One shared production-class graph for the application's architecture fitness tests.
 *
 * <p>Each rule retains its own package predicates. Sharing the complete graph avoids retaining
 * overlapping copies of the same classes and their resolved dependencies. The import includes
 * production classes in module JARs, including plugins, and keeps ArchUnit's dependency resolution
 * unchanged. Only test classes are excluded, as in the original architecture tests.
 */
public final class ProductionArchitectureClasses {

  private ProductionArchitectureClasses() {
    // Utility class.
  }

  /** Import once on first use; subsequent rules share the same graph in this test JVM. */
  public static JavaClasses all() {
    return Holder.CLASSES;
  }

  private static final class Holder {
    private static final JavaClasses CLASSES =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.hammer.audio");
  }
}
