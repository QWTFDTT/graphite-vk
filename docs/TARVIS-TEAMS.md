# TARVIS guest transport attribution and integration

Guest credential provider and its protocol/storage tests are adapted from Ivan4537/WDTT-Plus, commit d5b1048bf8adceb173bd6bbd6f4b042714a55055 (TARVIS v22 era), under GPL-3.0. Original project: https://github.com/Ivan4537/WDTT-Plus . Graphite retains GPL-3.0 and distributes corresponding source.

The provider is isolated behind a short-lived helper process. It contacts only the fixed VK Teams and OK calls HTTPS services, not the VPN peer or Graphite administration. Its AES-GCM state and uncertain-write/rate-limit protection are retained. The key is supplied over private stdin and encrypted with Android Keystore at rest. No account cookies, administrator password or bearer token are sent to Teams.

Graphite retains its existing native TURN/DTLS/WireGuard engine. The new provider does not migrate or replace the running server. Native admission still checks each user's revocable access and worker budget. One guest group is used to avoid multiplying quota across saved call aliases. Background refresh cannot acknowledge uncertain guest creation. One upstream test for its separate runtime sleep-policy implementation is not included; the credential-provider tests are retained.

This is not a guarantee of accessibility on every mobile provider. Guest-service restrictions and quotas still apply. First-time retrieval of a subscription needs a reachable control plane or an explicit offline profile.
