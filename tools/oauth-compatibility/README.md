# OAuth compatibility probe

This isolated project tests Boot 4.1.1's managed Spring Security Authorization Server, without loading Core configuration, local secrets, accounts, or a network listener.

The four tests exercise configured issuer discovery, mandatory PKCE for a public pre-registered client, S256 code exchange, wrong-verifier rejection, and code replay rejection through MockServlet.

The RSA key is an ephemeral test fixture, never an operator/production key. Consent is deliberately disabled in this library characterization only. Core must enable consent, bind one user/client/farm/grant, revalidate current rights, and implement audience/resource validation separately.

The default access-token audience is the client ID, not the supplied MCP resource URI. Adding the Authorization Server dependency alone therefore does **not** satisfy MCP authentication or RFC 8707 resource binding. This probe does not claim that Core OAuth, MCP authorization, approval, CSRF, or cross-farm isolation has been implemented.

Run from the repository root:

```powershell
mvn -f tools/oauth-compatibility/pom.xml test
```

References: [Spring Security Authorization Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/getting-started.html), [MCP authorization](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization).
