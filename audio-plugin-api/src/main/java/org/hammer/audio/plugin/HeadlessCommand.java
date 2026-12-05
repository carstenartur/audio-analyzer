package org.hammer.audio.plugin;

import java.io.IOException;
import java.io.PrintStream;

/** A headless command exposed by a runtime plugin through the Java service loader. */
public interface HeadlessCommand {
  /** Launcher flag owned by this command, including its leading dashes. */
  String flag();

  /** Execute with the arguments following the flag and write machine-readable output. */
  void execute(String[] arguments, PrintStream output) throws IOException;
}
