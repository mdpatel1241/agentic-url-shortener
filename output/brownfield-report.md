# Engineering summary: brownfield

Requirement: Let users give a link an optional lifetime in seconds. After that, visitors must get 410 Gone. Existing links must keep working.

Result: **released**

## Design

Problem: Add an optional lifetime to links

### Open questions

- Assumption: The statistics of an expired link stay available.

### Affected code

- `Api`, endpoints [GET /health, POST /api/links, DELETE /api/links/{code}, GET /api/links/{code}/stats, GET /{code}]
- `Link`
- `LinkService`, stored data must stay readable

### Decisions

- Check the time when a link is followed. No background job is needed and the moment is exact.
- Save the end time and not the lifetime, so a restart cannot extend a link.
- The new field is optional, so old data needs no migration.

### Tasks

| Task | What | After |
|---|---|---|
| link | Add the end time to the link |  |
| service | Check lifetimes | link |
| api | Accept ttlSeconds | service |
| openapi | Describe ttlSeconds and 410 |  |
| tests | Lifetime tests | service |

### Risks

- The old version cannot read the new field, so going back needs a copy of the data file.

## Release readiness

9 tests passed, source 7ec026911394f9ea. All files follow the policy. openapi.yaml describes every endpoint.

| Criterion | Passed test |
|---|---|
| A link works until its lifetime ends and gives 410 from that exact moment | `ExpiryTest#testExpiry` |
| A lifetime below one second is refused | `ExpiryTest#testInvalidTtl` |
| Links saved by the old version still work | `ExpiryTest#testOldData` |
| Existing behaviour is unchanged | `ApiTest#testCreateRedirectDelete` |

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
  approve-design --> code_service
  code_link --> code_service
  approve-design --> code_api
  code_service --> code_api
  approve-design --> code_openapi
  approve-design --> code_tests
  code_service --> code_tests
  code_link --> test
  code_service --> test
  code_api --> test
  code_openapi --> test
  code_tests --> test
  code_link --> security
  code_service --> security
  code_api --> security
  code_openapi --> security
  code_tests --> security
  code_link --> contract
  code_service --> contract
  code_api --> contract
  code_openapi --> contract
  code_tests --> contract
  code_link --> document
  code_service --> document
  code_api --> document
  code_openapi --> document
  code_tests --> document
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
| steps started | 27 |
| success rate | 96% |
| most steps at once | 4 |
| retries | 0 |
| sent back | 1 |
| rollbacks | 6 |
| mean time to recovery | 2181 ms |
| total time | 4192 ms |

Limitations: see README.md. A person still decides about the deployment.
