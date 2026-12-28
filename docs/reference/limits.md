# Limits

This page lists the limits of `bacnet` and their defaults. A command that reaches a limit says so: it
does not cut a result without a message. Where a range is given, an option can change the limit.
`bacnet describe` gives the same table in JSON. `bacnet describe --output md --page limits` writes this
page.

| Item | Default | Range |
|---|---|---|
| `--timeout` (APDU timeout) | 3s | 100ms to 60s |
| `--retries` | 2 | 0 to 10 |
| `--ttl` (foreign-device registration) | 300 s | 30 to 65535 s |
| `discover --wait` | 3s | 1s to 60s |
| devices in one discovery (`discover --max`) | 5000 | 1 to 100000 |
| objects read for one device (`objects --max`) | 10000 | 1 to 100000 |
| `watch --poll` | 10s | 1s to 1d |
| `watch --duration` | none: until Ctrl+C | 1s to 30d |
| `watch --count` | none: no limit | 1 to 1000000 |
| objects in one `watch` | 256 | fixed |
| points in one points file | 10000 | fixed |
| `ping --count` | 4 | 1 to 10000 |
| site profile, points file, BACnet/SC file | 1 MiB | fixed |
| cache: devices of one site | 5000 | fixed |
| cache: objects of one device | 10000 | fixed |
| cache: file size | 8 MiB | fixed |
| cache: age of an entry that is used | 24h | fixed |
| audit trail: file size before it turns | 10 MiB | fixed |
| audit trail: old files kept | 5 | fixed |
| points read from one device (`ede export --max-points`) | 10000 | 1 to 100000 |
| devices of an EDE set (`sim --max-devices`) | 1000 | 1 to 1000 |
| objects of one device of an EDE set (`sim --max-objects`) | 10000 | 1 to 10000 |
| `sim --period` | 5s | 1s to 1h |
| `sim --duration` | none: until Ctrl+C | 1s to 30d |
| `sim --allow-write`, `--allow-ack`, `--allow-recipients`: addresses of each option | none: everything is refused | 1 to 32 |
| `auth-token --verify-with`: key file | 4 KiB | fixed |
| `sim --state-dir`, `serve` with `state-dir`: state file of one device | 16 MiB, 10000 states | fixed |
| `serve`: configuration file | 1 MiB | fixed |
| `serve`: devices behind one gateway | 1000 | fixed |
| `serve`: objects of one device | 10000 | fixed |
| `serve`: bytes of one File object (`file.max-size`) | 1 MiB | 1 byte to 1 MiB |
| `serve`: objects that the network creates in one device (`object-management.max-objects`) | 100 | 1 to 1000 |
| `serve` with `state-dir`: writable files and log records of one device | 10.5 MiB | each Event Log counts for 256 KiB; each Trend Log and Trend Log Multiple for 32 bytes for each object of each record of `buffer`, at most 256 KiB |
| `serve`: programs that run at once (`limits.scripts`), for the sources and for the writes each | 4 | 1 to 64 |
| `serve`: bytes read from a program or a file (`limits.output-bytes`) | 64 KiB | 1 KiB to 16 MiB |
| `serve`: bytes of an HTTP answer (`limits.http-bytes`) | 1 MiB | 1 KiB to 64 MiB |
| `serve`: lines of standard input in one second (`limits.stdin-lines-per-second`) | 100 | 1 to 10000 |
| `serve`: bytes of one line of standard input | 64 KiB | fixed |
| `serve`: period of a source (`every`) | 10s | 1s to 1d |
| `serve`: run of an `exec` source (`timeout`) | 5s | 100ms to 10m |
| `serve`: request of an `http` source (`timeout`) | 10s | 100ms to 10m |
| `serve`: run of an `on-write` program (`timeout`) | 2s | 100ms to 55s |
| `serve`: one request of a client of `--metrics` | 5s | fixed |
| `serve`: arguments of one program | 64, each at most 4096 characters | fixed |
| `serve`: records of one Trend Log or Trend Log Multiple (`log.buffer`) | 1440 | 1 to 10000 |
| `serve`: log interval (`log.every`) | 1m | 1s to 1d |
| `serve`: objects of one Trend Log Multiple (`log.objects`) |  | 1 to 32 |
| `serve`: objects that one Schedule writes (`schedule.targets`) |  | 1 to 32 |
| `serve`: interval of the time (`time-master.every`) |  | 1m to 30d |
| `serve`: recipients of the time, in each of the two lists of `time-master` |  | 0 to 32 |
| records read by one `trend` (`--limit`) | 100000 | 1 to 10000000 |
| events read from one device (`alarms`, `ack`) | 10000 | fixed |
| size of one file of `file get`, `file put`, `backup` and `restore` (`--max-size`) | 64 MiB | 1 octet to 1 GiB |
| records of one file with record access | 1000000 | fixed |
| entries shown by `audit log` (`--last`) | 100 | 1 to 10000 |
| `mcp`: one message from the agent | 1 MiB | fixed |
| `mcp`: the answer to one tool call; a larger result goes to a file of the state directory | 256 KiB | fixed |
| `mcp`: result files kept in the state directory | 20 | fixed |
| `mcp`: tool calls that wait or run at once | 16 | fixed |
| `mcp`: tool `watch` (`duration`, `count`) | both required | 1s to 300s, 1 to 1000 |
| `mcp`: points of the tool `read_multiple` |  | 1 to 1000 |
| `mcp --allow-write`: entries of `mcp.writable` in a site profile |  | 1 to 1000 |
| `mcp --validate-each-write`: wait for the answer of the person (MCP 2025-11-25) | 5 min | fixed |
| `mcp --validate-each-write`: questions that wait for the retry of the agent (MCP 2026-07-28) | 16, each valid 10 min | fixed |
| `bbmd run`: peers (`--peer`) |  | 0 to 127 |
| `bbmd run`: foreign devices registered at once (`--foreign-devices`) | 16 | 0 to 128 |
| `bbmd run`: networks of `--allow-foreign` | any sender | 1 to 32 |
| `bbmd run`: broadcasts forwarded each second (`--max-broadcasts`) | 100 | 1 to 10000 |
| `sc hub`: nodes connected at once (`--max-connections`) | 100 | 1 to 1000 |
| `sc hub`: CA certificates (`--ca`) |  | 1 to 8 |
| `sc cert`: names of one run |  | 1 to 64, each with at most 16 addresses and names |
| `sc cert`: validity of the certificates (`--days`) | 30 days | 1 to 825 days |
| `bbmd run`, `sc hub`, `ui`: run time (`--duration`) | until Ctrl+C | 1s to 30d |
| `ui`: tasks that run at the same time |  | 8; one change at a time |
| `ui`: tasks in the list |  | 100; the oldest that ended go first |
| `ui`: events of one task |  | 10000, and 16 MiB of text; the oldest go first |
| `ui`: pages open at the same time |  | 4 |
| `ui`: body of a request |  | 64 KiB |
| `ui`: changes that wait for a confirmation |  | 16, each valid 5 min |
| `ui`: result of one task |  | 64 MiB; 128 MiB for all tasks |
| `ui`: one upload |  | 64 MiB; 256 MiB and 2000 files for all uploads |
| `ui`: requests of one change that the page lists |  | 2000; it always gives the total |
| `ui`: wait for the answer to a question of a task |  | 5 min, then no |
