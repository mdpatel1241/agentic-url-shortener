# Agentic URL shortener

Give this system a requirement. Its agents analyse it, plan the tasks, write the code and test it. A person approves
the design and the release. The product it builds is a URL shortener.

## Steps to run

**You need** JDK 21 or newer (`java -version`) and Maven 3.9 or newer (`mvn -version`). Run every command in the folder
that contains `pom.xml`.

**1. Build**

```
mvn package -DskipTests
```

Expected: `BUILD SUCCESS`. This creates `target/app.jar`.

**2. Run the three scenarios**

```
java -jar target/app.jar all
```

Expected: `greenfield: released`, `brownfield: released` and `ambiguous: released`. The brownfield scenario shows
`rollbacks 6`, because it contains a planted bug that the system has to find and repair. The reports are in `output`.

**3. Make the decisions yourself**

```
java -jar target/app.jar ambiguous --interactive
```

The first two scenarios run on their own. Then the possible answers are shown in brackets:

| It asks | Enter |
|---|---|
| `How many links may one client create per minute?` | `5` (a text such as `abc` is refused) |
| `approve-design` | `approve`, `reject`, or `limit=20` to change the answer |
| `approve-release` | `approve` or `reject` |

Expected: `ambiguous: released`, or `STOPPED` if you rejected. Run step 2 again to restore the standard result.

**4. Use the URL shortener**

```
java -jar target/app.jar serve
```

Expected: `URL shortener is running on http://localhost:8080`. Leave it running and use a second terminal:

| Command | Expected |
|---|---|
| `curl -d '{"url":"https://example.com/page","alias":"demo"}' localhost:8080/api/links` | `shortUrl` ends with `/demo` |
| `curl -i localhost:8080/demo` | `301` and `Location: https://example.com/page` |
| `curl localhost:8080/api/links/demo/stats` | `"total":1` |
| `curl -d '{"url":"https://example.com","alias":"short","ttlSeconds":5}' localhost:8080/api/links` | `expiresAt` has a value |
| `curl -i localhost:8080/short` after 5 seconds | `410` and `this link has expired` |
| `curl -d '{"url":"http://localhost/x"}' localhost:8080/api/links` | `only public domain names are allowed` |

Stop it with Ctrl+C. Links are kept in `links.jsonl`; delete that file to start again.

**5. Run all automatic tests**

```
mvn verify
```

Expected: `Tests run: 13, Failures: 0`. This can take a few minutes, because it also runs the scenarios.

**6. Check that an audit log was not changed**

```
java -jar target/app.jar check-audit output/brownfield-audit.jsonl
```

Expected: `The audit log is intact.`

**If something goes wrong**
- `Unable to access jarfile target/app.jar`: do step 1 first and wait for `BUILD SUCCESS`.
- `Address already in use`: another program uses port 8080. Start with `PORT=8081 java -jar target/app.jar serve`.
- `this alias is already used`: choose another alias or delete `links.jsonl`.

| Folder | What is in it |
|---|---|
| `src/main/java/orchestrator` | The agent system |
| `src/main/resources/scenarios` | Per scenario: the requirement and the recorded agent answers |
| `output` | Results of the last run: the service, a report and an audit log per scenario |
| `screenshots` | The commands above, running |

## The three scenarios

| Scenario | Requirement | What to look at |
|---|---|---|
| Greenfield | Build the service | [Report](output/greenfield-report.md): tasks, parallel steps, a test for each criterion |
| Brownfield | Let links expire | [Report](output/brownfield-report.md): affected code, a failed test, 6 changes rolled back, repair |
| Ambiguous | "Safer", "a lot of traffic" | [Report](output/ambiguous-report.md): open questions, assumptions, a reviewer changes 60 to 30 |

**What is recorded and what is live:** by default the agents replay recorded answers, so every run gives the same result
without a network. The decisions of the reviewer are scripted, and the brownfield bug was put in on purpose to show the
repair. Scheduling, gates, compiling, testing, rollback and release are live.

With `--model`, a language model answers instead and the recorded answers are the fallback. Set `MODEL_URL` (a chat
completions API), `MODEL_KEY` and `MODEL_NAME`. This was tested only with a local stand-in, not with a real model.

## Architecture

**Agents propose, the engine decides, people approve.** Agents only return text. One thread checks the gates, applies
the change and can undo it.

```mermaid
flowchart LR
  requirements --> clarify & impact --> plan --> design --> A{{approve design}}
  A --> code[code: one step per planned task] --> test & security & contract & document --> readiness
  readiness --> B{{approve release}} --> release
  test -. failed: roll back and repair .-> code
  A -. revise .-> clarify
```

| Class | Job |
|---|---|
| `Engine`, `Node` | Runs the graph: parallel steps, gates, retries, rollback, re-planning |
| `Workflow` | Defines the steps above |
| `Agent` | Recorded answers or a language model |
| `Human` | Scripted decisions or the terminal |
| `Policy`, `TestRunner`, `Workspace` | Safety rules, compiling and testing, files with undo |
| `AuditLog`, `Metrics` | What happened and how reliable it was |

| Control | How it works |
|---|---|
| Gates | An entry check before a step and an exit check on its result |
| Retry and fallback | 2 attempts, then the fallback if there is one, then stop |
| Repair and re-planning | Only the step that was sent back and the steps after it run again. Repairs are limited to two |
| Rollback | Every change can be undone, newest first |
| Safe stop | A file named `STOP`, a time limit, a rejection or a policy violation |
| Policy | Allowed folders and libraries, no secrets, no new processes, no removed tests |
| Change control | Existing code may change only where the impact analysis expected it |
| Approval | Recorded with the name of the person and the hash of what was approved. Only the tested source can be released |
| Audit | Every line contains the hash of the line before it, and every step its duration and the hashes of its inputs |
| Metrics | Success rate, retries, rollbacks, mean time to recovery, total time |

The service has six classes: `Api` (endpoints), `LinkService` (rules and storage), `Link`, `RateLimiter`, `LinkException`
and `ErrorHandler`, which turns every exception into the same JSON format:

```
{"status":404,"error":"Not Found","message":"there is no such link","path":"/unknown"}
```


The API is described in [openapi.yaml](output/url-shortener/openapi.yaml).

**How the service would scale** (a design, not built here). Reads are much more frequent than writes, so popular links come
from a cache. Each server reserves its own range of numbers and needs the range service only when that range is used up.

```mermaid
flowchart LR
  user --> LB[load balancer] --> S1[server 1] & S2[server 2]
  S1 & S2 --> cache[(cache, such as Redis)] --> db[(database, such as Cassandra or PostgreSQL)]
  S1 & S2 -. next range .-> R[range service, such as ZooKeeper]
```

## Engineering summary

**Decisions and trade-offs**
- Plain Java instead of Spring Boot: less to learn and nothing hidden, but more code for the endpoints. With Spring,
  `ErrorHandler` would be a `@RestControllerAdvice`.
- No separate cache, because all links are already in memory. A cache is needed once the links are in a database.
- A small engine instead of a workflow library, because orchestration is the point of the exercise. In production I
  would look at Temporal first.
- The service keeps its data in one append-only file. It is simple and survives a crash. PostgreSQL is the next step.
- A code is a number in base 62 (5 characters, about 916 million links) plus 2 random characters, so it is unique and
  hard to guess. The numbers are reserved in ranges of 1000.
- Redirects use 301 with `Cache-Control: no-store`. Without that header browsers would skip the service and clicks would
  not be counted.

**Assumptions**
- The service is built first and then improved, so each scenario starts from the result of the one before.
- "A lot of traffic" had no number, so none is promised.

**Risks**

| Risk | Answer |
|---|---|
| An agent writes harmful code or removes tests | Policy check, impact check and approval |
| A run never ends | Limits on attempts, repairs and time |
| Something other than the tested code is released | The source hash is compared before the release |
| The system guesses | Questions go to a person, and defaults are listed as assumptions |

**Testing**
- `OrchestratorTest` covers each control and runs all three scenarios. It also checks that `output/url-shortener` is
  exactly what they produce.
- Every scenario runs the service's own tests: unit tests, and HTTP tests against the real server.
- Not tested: a real language model, load and Windows.

**Limitations**
- One process on one machine. A run that was interrupted has to be started again.
- Without `--model`, only the three prepared requirements work. Anything else stops.
- The policy looks for text patterns, and generated tests can still reach the disk and the network. Use a container for
  code from a real model.
- The service has one API key, no HTTPS of its own, and a power failure can lose the last writes.
