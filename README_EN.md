# Charge Item Dictionary Audit

## Product Positioning

A single-seat desktop tool for hospital finance offices. Drop a new version of the HIS charge-item price table into a watched folder and get back a list of suspected duplicate entries and mis-hierarchied items, each carrying the original catalog row number and the exact regulatory clause behind the verdict. Users check the items they agree with and submit one pending review change order to the hospital HIS dictionary maintenance interface; the tool never modifies the production dictionary itself. When the model endpoint is unreachable, deterministic checks still run and semantic verdicts fall back to `unknown` for manual review.

## Core Capabilities

- Four real ingestion paths: HIS dictionary HTTP API, read-only Oracle JDBC view, file drop (xlsx/csv), and official public price catalog.
- Deterministic audit rules R1–R7: same-code duplicates, Tarjan cycle paths, dangling parents, 14-category misclassification, multi-parent attachments.
- Semantic judgement within a candidate set: four-value verdicts with refusal guardrails, minimum evidence sets that drill back to source rows, and decomposition-fee derivation.
- OpenAI-compatible model gateway with environment-variable configuration, bounded retries, circuit breaking, and full call audit metadata.
- Idempotent writeback of pending-review change orders (sha256 idempotency key, receipt reuse on HTTP 409, dead-letter replay).
- Local SQLite state store, append-only hash-chained audit log, system-tray resident shell with inbox monitoring, and a local web workbench on 127.0.0.1.

## Quick Start

Requires JDK 17+ and Maven. Set the endpoint and credential environment variables described in `.env.example`, then:

```bash
mvn -q -DskipTests package
./verify.sh
mvn -q -DskipTests exec:java -Dexec.args="serve --port 8765"
```

Open `http://127.0.0.1:8765/` to reach the workbench, or run `audit --file tests/samples/price_table_sample.xlsx --out out/audit.csv` for the command-line path. Full installation, configuration, scenarios and verification details: see README.md (Chinese).

## Repository Layout

```
charge-item-dict-audit/
├── pom.xml                  # Java 17 + Maven build
├── src/main/java/           # model / normalize / ingest / merge / audit / semantic / submit / persist / desktop / web
├── src/main/resources/      # local web workbench, Lucide SVG icons, design tokens
├── tests/gold/              # 60 human-annotated gold cases (truth set)
├── tests/stress/            # generated stress data (not used for accuracy)
├── tests/samples/           # realistic-shape sample price tables
├── reports/                 # gold matrix, benchmark, scale and audit reports
├── design-system/           # design tokens (source of truth)
├── docs/                    # design, UI stack, concepts and screenshots
└── scripts/                 # token build, screenshot capture, benchmark and catalog fetch scripts
```

Full documentation: see README.md (Chinese).

---

## Follow Us

Scan the QR code to follow our official account for updates and community access:

![Follow Us](qrcode.jpg)