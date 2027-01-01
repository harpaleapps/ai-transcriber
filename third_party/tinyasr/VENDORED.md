Source of https://github.com/dkaraush/tinyasr (Apache-2.0, see LICENSE) at commit
388ffb2eb7d3ba39d9c6b39272f2d6a47b1dc454, unmodified: `src/`, `include/`, `Cargo.toml`, `LICENSE`.

Copied in rather than referenced as a git dependency because the upstream repository carries every
model in its history (about 2 GB to clone). To update, copy the same four items from a newer commit
and the matching model files into `app/src/main/assets/models/` (gunzip them first).
