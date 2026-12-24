# Excused findings of the code scans

A high finding stops a merge unless it is listed here with a date, a reason and a test that proves the reason. Look at an entry again when its class changes.

| Tool and rule | Where | Since | Why it is no fault | Proven by |
|---|---|---|---|---|
| CodeQL `java/spring-disabled-csrf-protection` | `SignInAutoConfiguration.protectedByToken`, the services behind the edge | 2026-12-24 | A foreign page can only misuse what a browser sends by itself. A service accepts nothing but an access token in the `Authorization` header, keeps no session and reads no cookie. The browser never talks to a service: it talks to the edge, where the protection is switched on for every address. | `EndpointRefusals.whatABrowserSendsByItselfNeverSignsIn`, `CsrfIT` |

A service that starts to read a cookie, or that is reached without the edge, ends this excuse.
