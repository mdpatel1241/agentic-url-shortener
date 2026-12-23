# Engineering summary: greenfield

Requirement: Build a URL shortener with APIs to create and delete short links, redirects, click analytics per day, and data that survives a restart.

Result: **released**

## Design

Problem: Create the URL shortener service

### Open questions

- Assumption: Users may choose their own short code (alias) with 3 to 30 characters.

### Affected code

- There is no existing code.

### Decisions

- Append every change to one file. It is simple and a crash can only damage the last line. Alternative: PostgreSQL, needed for several instances.
- Make codes from a number in base 62 plus 2 random characters. Numbers are reserved in ranges, so several servers can create codes without a clash. Alternative: only random codes, which need a check in the database every time.
- Redirect with 301, because the address of a link never changes. Browsers may not store it, so every click is counted.
- Listen only on this machine unless an API key is set.
- No separate cache, because all links are already in memory. A cache is needed once the links are in a database.

### Tasks

| Task | What | After |
|---|---|---|
| link | The link record |  |
| exception | Exception with an HTTP status |  |
| errors | One handler for all errors | exception |
| service | Rules and storage | link,exception |
| api | HTTP endpoints | service,errors |
| openapi | API description |  |
| service-tests | Unit tests | service |
| api-tests | HTTP tests | api |

### Risks

- Everything is in memory and one file, so only one instance can run.
- A power failure can lose the last writes.

## Release readiness

6 tests passed, source 0388d3eb8c7fb903. All files follow the policy. openapi.yaml describes every endpoint.

| Criterion | Passed test |
|---|---|
| A link can be created, followed, counted and deleted | `ApiTest#testCreateRedirectDelete` |
| Links and clicks survive a restart, even after a half-written line | `LinkServiceTest#testRestart` |
| Codes have 7 characters and never repeat, even after a restart | `LinkServiceTest#testUniqueCodes` |
| Bad addresses and used aliases are refused | `LinkServiceTest#testInvalidInput` |
| Managing links needs the API key if one is set | `ApiTest#testApiKey` |
| Every error has the same JSON format and shows no internal details | `ApiTest#testErrorFormat` |

## Steps that ran

```mermaid
flowchart LR
  requirements --> clarify
  requirements --> impact
  requirements --> plan
  clarify --> plan
  impact --> plan
  plan --> design
  design --> approve-design
  approve-design --> code_link
  approve-design --> code_exception
  approve-design --> code_errors
  code_exception --> code_errors
  approve-design --> code_service
  code_link --> code_service
  code_exception --> code_service
  approve-design --> code_api
  code_service --> code_api
  code_errors --> code_api
  approve-design --> code_openapi
  approve-design --> code_service-tests
  code_service --> code_service-tests
  approve-design --> code_api-tests
  code_api --> code_api-tests
  code_link --> test
  code_exception --> test
  code_errors --> test
  code_service --> test
  code_api --> test
  code_openapi --> test
  code_service-tests --> test
  code_api-tests --> test
  code_link --> security
  code_exception --> security
  code_errors --> security
  code_service --> security
  code_api --> security
  code_openapi --> security
  code_service-tests --> security
  code_api-tests --> security
  code_link --> contract
  code_exception --> contract
  code_errors --> contract
  code_service --> contract
  code_api --> contract
  code_openapi --> contract
  code_service-tests --> contract
  code_api-tests --> contract
  code_link --> document
  code_exception --> document
  code_errors --> document
  code_service --> document
  code_api --> document
  code_openapi --> document
  code_service-tests --> document
  code_api-tests --> document
  test --> readiness
  security --> readiness
  contract --> readiness
  document --> readiness
  readiness --> approve-release
  approve-release --> release
```

## Metrics

| Metric | Value |
|---|---|
| steps started | 21 |
| success rate | 100% |
| most steps at once | 4 |
| retries | 0 |
| sent back | 0 |
| rollbacks | 0 |
| mean time to recovery | - |
| total time | 2844 ms |

Limitations: see README.md. A person still decides about the deployment.
