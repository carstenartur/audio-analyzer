# Publishing a release

The **Release Workflow** uses Maven Release Plugin 3.3.1 to create the release commit,
annotated tag and next-development commit. The root POM must initially declare
`X.Y.Z-SNAPSHOT`; for `0.1.0-SNAPSHOT`, the default plan releases `0.1.0` and prepares
`0.1.1-SNAPSHOT`. An exact later development version or a minor/major increment can
be selected in the workflow.

## Qualification and publication

Real releases run from `master`. Checkout is pinned to the dispatch commit, so
rerunning an older workflow cannot silently publish a newer version from a moving
branch. A dry run checks out the selected ref's dispatch commit and executes the
same local Maven preparation and packaging, without pushing refs or changing
GitHub releases or pull requests. Use a disposable checkout for a local dry run:
it creates local commits and a tag.

Maven `release:prepare` runs `spotless:apply clean verify` before creating the tag.
The formatter normalizes Maven's rewritten XML before verification and runs again
after the next-development rewrite, before that commit. The outer
`screenshot-tests` profile includes its otherwise inactive module in Maven's version
rewrite. `skipITs=true` skips its Docker/browser Failsafe tests; ordinary unit tests,
coverage and static quality checks still run. Browser QA remains a separate release
readiness check.

The root-only `release-metadata` profile updates and stages `CITATION.cff`,
`CITATION.md`, `.zenodo.json` and `codemeta.json` before both Maven commits. It never
commits or tags itself. This relies on the configured Git executable SCM provider:
its commit includes the staged metadata together with the reactor POMs.

`release:perform` checks out the exact local Maven tag in `target/checkout`. For a new
release it packages that already-qualified tag with tests skipped, avoiding a second
full test run. The asset helper then creates a desktop ZIP preserving `lib/`, a
standalone workbench JAR and `SHA256SUMS`. The checksums are checked before publication.

The release branch, Maven tag and next-development branch are pushed atomically.
A draft is populated and published only after the complete asset set is verified.
The next-development branch gets a pull request against protected `master`; the
workflow never pushes `master`.

## Retry behavior

A retry requires the annotated tag, its matching release branch and the expected
next-development branch. The release commit must have the selected dispatch commit
as its only parent, and the development commit must have the release commit as its
only parent. All POM versions and release metadata must agree. Missing or conflicting
state causes an error without replacing refs. If `master` has advanced beyond the
dispatch commit, the workflow stops rather than preparing another release.

For an existing tag, `perform` runs a fresh `clean verify` instead of repeating
`prepare`. Its small `release.properties` descriptor selects the checked tag through
`scm.url` and `scm.tag`; `perform` has no `-Dtag` parameter. There is still only one full
qualification in the retry.

Existing draft assets must match the rebuilt files' SHA-256 digests. Only missing
assets are uploaded; no `--clobber` operation is used. Published assets are checked
but never changed. Conflicting assets require investigation and a new release when
the published contents must change.

## Local checks

Run the fast planning and packaging tests, then the actual Maven/SCM rehearsal:

```bash
python3 .github/scripts/test-release-version-plan.py
python3 .github/scripts/test-prepare-release-assets.py
python3 .github/scripts/rehearse-maven-release.py --maven "$PWD/mvnw"
```

The rehearsal creates a temporary Git repository with an ordinary module and a
profile-only module. It first reproduces the POM-formatting failure without the
normalization step, then runs the real `prepare` and `perform` goals using `validate`
and the actual Spotless configuration. It checks both committed versions for
formatting, all four metadata files, and fresh-descriptor
recovery. Its Git regression accepts the matching source and rejects an older tag
for a newer source or merge commits in the release chain.
`--local-repository /absolute/path` selects an existing Maven cache.
It does not publish or push anything. The full application still requires the
repository's `./mvnw -B clean verify --file pom.xml` gate before changes are committed.

See the [release-readiness checklist](../qa/release-readiness-checklist.md) for the
remaining application and documentation QA.
