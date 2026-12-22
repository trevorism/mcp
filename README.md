# mcp
![Build](https://github.com/trevorism/mcp/actions/workflows/deploy.yml/badge.svg)
![GitHub last commit](https://img.shields.io/github/last-commit/trevorism/mcp)
![GitHub language count](https://img.shields.io/github/languages/count/trevorism/mcp)
![GitHub top language](https://img.shields.io/github/languages/top/trevorism/mcp)

The Trevorism MCP server 

## Client setup

Agents sign in with a username and password. The server exchanges them with auth for an access token and caches it for
13 minutes, so the session never needs re-minting. Use a dedicated account with a long random password: changing the
password or deactivating the account cuts off access within 15 minutes. Claude Code stores the header in its config,
so treat that file as a secret.

```powershell
$credential = Get-Credential agent
$pair = "$($credential.UserName):$($credential.GetNetworkCredential().Password)"
$basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($pair))
claude mcp add --transport http trevorism https://mcp.project.trevorism.com/mcp --header "Authorization: Basic $basic"
```

For a short interactive session, register a user refresh token instead. It lasts a day.

```powershell
$token = Get-TrevorismRefreshToken
claude mcp add --transport http trevorism https://mcp.project.trevorism.com/mcp --header "Authorization: Bearer $token"
```

## Log access

`read_gcloud_logs` reads Cloud Logging with this server's own Google identity, so only platform operators can
see or call it: root-tenant admins, and root-tenant identities whose id is listed under `mcp.log-readers` in
`application.yml`. The `whoami` tool shows an identity's id.

## Build, test, deploy

```bash
gradle clean build  
```
