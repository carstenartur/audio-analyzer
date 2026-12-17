# Citation

If you use **Audio Analyzer**, please cite the archived software release and the repository.

## Research Resource Identifier

SciCrunch-approved resource citation: **Audio Analyzer, RRID:SCR_029479** ([resource resolver](https://scicrunch.org/resolver/SCR_029479)). Include the RRID alongside the DOI of the exact software release used. The RRID identifies the resource across versions and does not imply scientific validation.

## Preferred citation

Carsten Hammer. **Audio Analyzer**. Version 0.1.1-SNAPSHOT. 2026. Software. GitHub repository: https://github.com/carstenartur/audio-analyzer

Use the [Audio Analyzer project DOI](https://doi.org/10.5281/zenodo.20880130) for the software across releases. Cite the exact version for an experiment.

The current source uses [Regelsuche 0.5.5](https://doi.org/10.5281/zenodo.25141550) from Maven Central. The signal model fits waveforms with the Discovery SDK. The experimental acoustic module uses the Optimization SDK for measurement design.

[Audio Analyzer 0.1.0](https://doi.org/10.5281/zenodo.25135591) used [0.5.5-preview.3](https://github.com/carstenartur/Regelsuche/tree/9138b62f93bc3d7d07f7c9f567021cccb3f15186/maven). Use that pinned build when reproducing experiments from this release.

The Maven verification and release builds run `SoftwareCitationTest` against the resolved SDK jars. On upgrade, verify the release DOI and update the SDK version, metadata, documentation and reviewed version mapping together. Keep the references for earlier releases intact.

## BibTeX template

```bibtex
@software{hammer_audio_analyzer_2026,
  author       = {Hammer, Carsten},
  orcid        = {https://orcid.org/0009-0005-1047-6381},
  title        = {Audio Analyzer},
  version      = {0.1.1-SNAPSHOT},
  publisher    = {GitHub and Zenodo},
  url          = {https://github.com/carstenartur/audio-analyzer},
  license      = {MIT}
}
```

## Author identifier

Carsten Hammer's ORCID iD is [https://orcid.org/0009-0005-1047-6381](https://orcid.org/0009-0005-1047-6381).

## What to cite

- Cite the Zenodo DOI for stable archival reference once available.
- Cite the GitHub repository when referring to the active development version.
- Cite specific commits or release tags when reproducibility depends on the exact implementation state.

