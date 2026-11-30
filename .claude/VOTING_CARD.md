# Voting Card: Torio Direct Magnet Engine (Phase 4)
- [ ] **Option A [RECOMMENDED]**: Direct magnet/.torrent engine (user-supplied links, sequential streaming, localhost range proxy) + library ingestion into `Audiobooks/` + LibriVox / Internet Archive sources
- [ ] **Option B**: Keep TorBox-only streaming/downloading (no change)

Risks if A: libtorrent binding adds native size and a new dependency; sequential piece streaming over mobile data is slow to start on poorly seeded torrents [UNCERTAIN]; not device-tested. Not included: mirror rotation or Cloudflare/anti-bot header injection for existing scrapers (declined).
