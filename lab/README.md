# Folia integration laboratory

The runner starts a disposable Folia server bound to loopback and drives Minecraft protocol clients. The probe is a separate test plugin. It records each award, its owning region and the player's inventory and balances. The distribution directory supplies only binaries, cached server libraries and an already accepted Minecraft EULA.

## Windows setup

Use JDK 21, Maven, Python 3.10 or newer and Node.js 22. Prepare a directory containing Folia 1.21.11 build 14 as `server.jar`, its `eula.txt`, and the following jars under `plugins`.

- `nightcore-2.16.6.jar`
- `PlaceholderAPI-2.12.2.jar`
- `packetevents-spigot-2.11.2.jar`, or supply a path to ProtocolLib 5.4.0 as the third argument to `prepare_run.py`.

From the repository root, run the following commands with an unused destination. The script generates the flat world configuration, synthetic operators and seven crate fixtures.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
mvn verify
npm --prefix lab install
python lab/prepare_run.py C:/folia-distribution C:/crate-tests/sqlite/lab
$env:CRATES_BURST = '1'
node lab/integration.cjs C:/crate-tests/sqlite/lab
```

The SQLite run holds a write transaction while two player regions answer state requests. It also deliberately rejects writes to the limited-reward fixture, removes the fault and verifies that exactly one winning row is persisted. The `LAB_STORAGE_FAULT` entry identifies this expected exception. The report and both server logs are written beside the lab directory.

## MariaDB and Bedrock

On Windows, `mariadb.py` initializes a private MariaDB data directory and schema, generates temporary credentials, runs the same client scenarios against the MySQL driver and shuts down its own database process. Use a fresh destination.

```powershell
python lab/prepare_run.py C:/folia-distribution C:/crate-tests/mysql/lab C:/dependencies/ProtocolLib.jar
python lab/mariadb.py C:/crate-tests/mysql/lab 'C:/Program Files/MariaDB 12.2/bin'
```

For the Bedrock scenario, install ViaVersion and ViaBackwards 5.12.1 in the fixture and point `CRATES_GEYSER_DIR` at a disposable Geyser Standalone 2.12.1 build 1273 directory containing `Geyser.jar`. Bind both sides to loopback, set the Java destination to the fixture port, and enable offline login for the synthetic Bedrock client in this isolated instance. Set `CRATES_GEYSER_JAVA` to the Java 25 executable. The runner starts and stops this bridge, spends one physical key from a Bedrock 26.60 client and checks the diamond, the preview window and its inventory packets.
