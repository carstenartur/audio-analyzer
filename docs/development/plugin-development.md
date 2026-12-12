# Developing an Audio Analyzer plugin

Audio Analyzer plugins add analyses, signal sources, repeatable experiments, processing pipelines, result streams, visualizations, calibration procedures, benchmarks, exports or optional Swing views without coupling the host application to a concrete implementation.

The stable contract lives in `audio-plugin-api`. Plugins are discovered with Java `ServiceLoader`.

## Architectural boundary

A plugin implementation may depend on its own domain and DSP code, but host communication must use `org.hammer.audio.plugin` contracts.

The plugin API intentionally does not depend on:

- JavaSound;
- `audio-core`;
- `audio-dsp`;
- `audio-acquisition`;
- `audio-geometry`;
- Spring;
- JGit or Hibernate;
- concrete host application classes.

`ViewContribution` and `PluginAnalysisSession` are UI-facing exceptions: they use the JDK's `JComponent` so the desktop host can open a contributed view without depending on the plugin's implementation class. The live audio contracts in `org.hammer.audio.plugin.runtime` use neutral sample and clock data rather than importing an audio-domain or host class.

## Add the API dependency

Inside this repository, add:

```xml
<dependency>
  <groupId>audioin</groupId>
  <artifactId>audio-plugin-api</artifactId>
  <version>${project.version}</version>
</dependency>
```

For an external build, install or consume the matching API artifact and use an explicit compatible version. Do not compile a plugin against `audio-app`.

## Implement the plugin contract

The smallest useful plugin supplies metadata and uses default empty contribution lists:

```java
package example.audio.plugin;

import org.hammer.audio.plugin.AudioAnalyzerPlugin;
import org.hammer.audio.plugin.PluginDescriptor;

public final class MeasurementPlugin implements AudioAnalyzerPlugin {

  private static final PluginDescriptor DESCRIPTOR =
      new PluginDescriptor(
          "measurement-tools",
          "Measurement Tools",
          "1.0.0",
          "Additional repeatable audio measurements.",
          "https://example.invalid/measurement-tools",
          false);

  @Override
  public PluginDescriptor descriptor() {
    return DESCRIPTOR;
  }
}
```

Descriptor requirements:

- `id` is stable and machine-readable;
- `name` is suitable for menus and diagnostics;
- `version` follows a deliberate compatibility policy;
- `description` is one concise sentence;
- `documentationPath` points to maintained documentation or is `null`;
- `experimental` truthfully distinguishes research code from production-ready code.

## Register with ServiceLoader

Add this file to the plugin JAR:

```text
src/main/resources/META-INF/services/org.hammer.audio.plugin.AudioAnalyzerPlugin
```

Its content is the fully qualified implementation name:

```text
example.audio.plugin.MeasurementPlugin
```

The host loads providers from its runtime class loader. A plugin JAR must therefore be present on the application runtime classpath. The current plugin manager is not a hot-deploy directory watcher.

## Choose contribution types

`AudioAnalyzerPlugin` exposes independent immutable contribution lists:

|           Contribution           |                                          Use it for                                           |
|----------------------------------|-----------------------------------------------------------------------------------------------|
| `AnalysisContribution`           | An analyzer, derived snapshot or post-processing capability                                   |
| `DemoSignalContribution`         | A deterministic signal users can select for experiments                                       |
| `SignalSourceContribution`       | Microphone, synthetic, recording or dataset input                                             |
| `ExperimentContribution`         | A named repeatable experimental scenario                                                      |
| `PipelineContribution`           | A described DSP and analysis stage chain                                                      |
| `SnapshotStreamContribution`     | A per-frame result stream contract                                                            |
| `VisualizationContribution`      | UI-independent visualization metadata                                                         |
| `CalibrationContribution`        | A calibration procedure or persistent calibration state                                       |
| `BenchmarkContribution`          | A quality metric and evaluation procedure                                                     |
| `ExportFormatContribution`       | A serialization or report format                                                              |
| `ExperimentDocumentContribution` | A namespaced portable setup section with schema, compatibility checks and explicit migrations |
| `MenuContribution`               | A named action exposed by the host                                                            |
| `ViewContribution`               | A lazily created Swing component                                                              |
| `LiveAnalysisContribution`       | An executable live analysis with a host audio context and an owned view/session lifecycle     |

Return `List.of()` for unsupported contribution types. Do not return `null` or a mutable list.

## Add a portable experiment-document section

Override `AudioAnalyzerPlugin.experimentDocumentContributions()` when the plugin owns parameters
that must travel with an `.audioexp` setup. Return immutable contributions with stable section IDs;
the host namespaces each section under the plugin descriptor's stable ID. Implementations exchange
the framework-neutral `DocumentValue` model with the host rather than parsing document JSON themselves.

Keep these version identities independent:

|           Identity            |                                                   Purpose                                                   |
|-------------------------------|-------------------------------------------------------------------------------------------------------------|
| `PluginDescriptor.version`    | Installed package compatibility with the document's exact version or supported version range                |
| `schemaVersion`               | The shape of this section's parameter data; older supported versions need explicit adjacent migration steps |
| `algorithmVersion`            | The computation/interpretation compatibility identifier, independent of package or parameter-schema changes |
| `schemaId` and `schemaSha256` | The bundled local schema and its canonical digest; importing never retrieves remote schemas                 |

For a complete example, copy and adapt
[`GainDocumentContribution`](../../audio-experiment-document/src/main/java/org/hammer/audio/experiment/document/examples/GainDocumentContribution.java)
into your plugin. It defines schema version 2, a `gainLinear` → `gain` migration, a schema digest,
and semantic validation using only the stable plugin API. Register the contribution through your
plugin's `experimentDocumentContributions()` method as well as registering the plugin itself with
ServiceLoader. The example contribution is not installed in application hosts merely because its
source exists in the repository.

In a separate host-side test, register the plugin with `ExperimentDocumentService` and use
`PluginDocumentTestKit.verifyFixture` to compare legacy input with expected canonical output.
Check migration repeatability, normalization idempotence and diagnostic pointers. The checked-in
legacy/migrated gain fixture pair expects plugin ID `gain-plugin` and section ID `gain-settings`.
The standalone `ExperimentDocumentCli` uses an empty installed-plugin list, so it can inspect and
preserve these sections but cannot demonstrate that installed-plugin migration by itself.

The [portable document contract](../features/portable-experiment-documents.md#plugin-author-contract-and-fixture-kit)
specifies supported schema keywords, callback limits, adjacent migration rules, required/optional
compatibility behavior and fixture helpers. Read it before shipping a document contribution; the
host preserves unsupported sections instead of dropping them or automatically installing code.

## Add a desktop view only when needed

A view contribution supplies an id, title and component factory. The factory must create a fresh component for each invocation because the host owns the component lifecycle.

Prefer UI-independent analysis, pipeline, snapshot and visualization contracts when the same capability may be used by the web workbench or a headless application.

## Connect an executable analysis to current audio

Override `AudioAnalyzerPlugin.liveAnalysisContributions()` to contribute an analysis that uses the
desktop's active microphone, demo generator or recording replay. Each `LiveAnalysisContribution`
supplies `id()`, `title()` and `open(PluginRuntimeContext)`. The host calls `open` lazily on the Swing
event thread and owns the returned `PluginAnalysisSession`, which provides `component()` and an
idempotent, nonblocking `close()` method.

Use `context.subscribeAudio(PluginAudioListener)` instead of accessing an application singleton or
opening another microphone. The returned `PluginAudioSubscription` can be closed independently.
Closing also releases the host's ownership entry, so repeated subscriptions do not accumulate
closed listeners. Closure does not wait for plugin work: an already dispatched callback may still
arrive or finish, so callbacks must check their session's closed state before publishing results.
The host also closes every subscription belonging to the view when that view closes or its factory
fails. A plugin session must request cancellation of any additional workers it owns.

Audio callbacks run on a dedicated host worker, never on the capture thread or Swing event thread.
The host keeps at most eight pending blocks per subscription and discards the oldest pending blocks
under overload. This protects capture from slow analysis, but it does not guarantee complete audio
delivery. Compare `firstFrameIndex()` against the preceding block's end to detect a gap. Reset any
window or phase history after a gap or a change in `sourceGeneration()`; never concatenate samples
across different sources. The listener receives source-state changes before corresponding blocks,
including a stopped state when capture ends. Rapid transitions may be coalesced.

`PluginAudioBlock` contains sample rate, normalized channel samples, frame position and monotonic
host-arrival timestamp, taken before queued delivery. This timestamp shares the current host's
`System.nanoTime()` clock and measures delivery age even for file replay. It is not a stored
timestamp from the original recording, whose clock may belong to another process. Use frame
position and sample rate for the signal's time axis. Construction and `samples()` use defensive
copies. `channelView(int)` is a
read-only view by contract and must not be modified. The bridge performs conversion on its worker,
so capture callbacks only enqueue references. Render the latest immutable result on Swing rather
than running symbolic search in a paint method or action callback.

The older `AnalysisContribution`, `PipelineContribution` and `SnapshotStreamContribution` remain
metadata descriptions; registering one does not automatically execute it or add a runnable workflow
node. Reuse an analysis service behind both a live view and a `HeadlessCommand` when both entry
points are needed.

## Failure isolation

`PluginManager` loads each provider independently. A broken constructor, service declaration or descriptor is reported as one failed plugin and does not prevent other providers from loading.

That isolation is not a substitute for plugin testing. A plugin should verify:

- its service file resolves exactly the intended provider;
- `descriptor()` is non-null and stable;
- contribution ids are unique within the plugin;
- contribution lists are immutable;
- factories return new objects where required;
- experimental status and documentation links are accurate;
- no host-internal packages appear in imports.

## Reference implementation

`audio-experimental-acoustic` is the repository's broad reference plugin. Its `AcousticLocalizationPlugin` demonstrates all contribution families while keeping concrete localization and dataset code in the experimental module.

Use it as an API example, not as evidence that every experimental algorithm is production-ready.

## Packaging and launch

Build the plugin JAR and place it on the runtime classpath together with the application and its dependencies. For example:

```bash
DESKTOP_JAR=$(find audio-app/target -maxdepth 1 -type f \
  -name 'audio-app-*.jar' ! -name '*-workbench.jar' -print -quit)
java -cp "$DESKTOP_JAR:audio-app/target/lib/*:path/to/measurement-plugin.jar" \
  org.hammer.ExperimentWorkbenchLauncher
```

`org.hammer.ExperimentWorkbenchLauncher` is the desktop main class configured in the current
application JAR manifest. It installs the experiment-document actions and file-open handling as
well as the desktop workbench. Append an `.audioexp` path after the class name to open its preview
at startup. On Windows, use `;` as the classpath separator. This example extends the desktop runtime
classpath; placing a JAR beside the executable Spring Boot workbench does not install it into that
packaged application's classpath.

## Compatibility guidance

Until a published plugin compatibility policy says otherwise:

- compile against the exact intended `audio-plugin-api` version;
- avoid depending on snapshot internals outside the API package;
- treat contribution record/schema changes as API compatibility events;
- test the plugin against the packaged application version it will run with;
- pin versions in reproducible experiments.

## Documentation expectations

A professional plugin should ship:

- a purpose and scope statement;
- one first-use path;
- supported contribution list;
- input and output assumptions;
- deterministic example data where possible;
- known limitations;
- experimental or validation status;
- calibration and benchmark evidence for measurement claims.

Plugin documentation should be linked from `PluginDescriptor.documentationPath`. It should not turn the main project README into an implementation manual.
