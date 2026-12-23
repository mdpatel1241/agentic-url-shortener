# Engineering summary: ambiguous

Requirement: Make the shortener safer, and make sure it can handle a lot of traffic.

Result: **released**

## Design

Problem: Protect the service against abuse

### Open questions

- How many links may one client create per minute? **30** (changed by the reviewer)
- Assumption: "Safer" means that links may only point to public domain names.
- Assumption: "A lot of traffic" has no number, so none is promised. Redirects are never limited.

### Affected code

- `Api`, endpoints [GET /health, POST /api/links, DELETE /api/links/{code}, GET /api/links/{code}/stats, GET /{code}]
- `LinkService`, stored data must stay readable

### Decisions

- Count requests per client and minute. It is easy to understand. Alternative: a token bucket, which is smoother.
- Accept only public domain names. No lookup is needed, so creating links stays fast.
- Never limit redirects, because they are the real traffic.

### Tasks

| Task | What | After |
|---|---|---|
| limiter | Limit per client |  |
| service | Refuse unsafe addresses |  |
| api | Use the limit | limiter |
| openapi | Describe 429 |  |
| tests | Abuse tests | api,service |

### Risks

- Behind a proxy all clients share one address, so the limit has to move to the proxy.
- A public name can still point to a private address.
- There was no load test.

## Release readiness

12 tests passed, source 0217e0ddf51a80a1. All files follow the policy. openapi.yaml describes every endpoint.

| Criterion | Passed test |
|---|---|
| Links to local or private addresses are refused | `AbuseTest#testPrivateAddresses` |
| A client that creates too many links has to wait, other clients do not | `AbuseTest#testLimitPerClient` |
| Creating links is limited, following them is not | `AbuseTest#testRedirectsNotLimited` |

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
  approve-design --> code_limiter
  approve-design --> code_service
  approve-design --> code_api
  code_limiter --> code_api
  approve-design --> code_openapi
  approve-design --> code_tests
  code_api --> code_tests
  code_service --> code_tests
  code_limiter --> test
  code_service --> test
  code_api --> test
  code_openapi --> test
  code_tests --> test
  code_limiter --> security
  code_service --> security
  code_api --> security
  code_openapi --> security
  code_tests --> security
  code_limiter --> contract
  code_service --> contract
  code_api --> contract
  code_openapi --> contract
  code_tests --> contract
  code_limiter --> document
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
| steps started | 22 |
| success rate | 100% |
| most steps at once | 4 |
| retries | 0 |
| sent back | 1 |
| rollbacks | 0 |
| mean time to recovery | - |
| total time | 2910 ms |

Limitations: see README.md. A person still decides about the deployment.
