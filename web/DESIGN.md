# APIForge portal

The public overview at / uses example metrics so visitors can try the controls without credentials. Open /workspace#analytics for live measurements. The original /?tenant=… links and /catalog?tenant=… both open the public directory.

## Visual system

Use src/theme.css as the token source. The screenshot reference supplied the visual direction. The values are estimates.

| Role | Default |
| --- | --- |
| Page, surface, divider | #fafafa, #ffffff, #e9e9e9 |
| Text, supporting text | #181818, #717171 |
| Action, active text, success | #f47b09, #bc5100, #078452 |
| Series | Orange, blue, green, violet with labels |
| Type | Self-hosted Inter Variable, 13px body, 12px secondary, 22px page titles, 24px metrics |
| Geometry | 8px control radius, 1px dividers, 60px toolbar, 56px icon rail |

Use the shared Shell for navigation and keyboard search. Ctrl or Command plus K focuses search. Escape dismisses it. The theme choice stays in browser storage. The sidebar collapses into a rail on tablets and a drawer on phones. The dashboard shifts from three columns to two and then one.

## Identity screens

Fresh local realm imports select the apiforge login theme. For an existing realm, install deploy/themes/apiforge under the Keycloak themes directory on every instance, then select apiforge under Realm settings → Themes → Login theme. Leave existing users and realm data in place. The theme inherits Keycloak forms and validation. It uses the system font so sign-in works independently of the portal bundle.

## Verification

Run npm test and npm run build from web. With the local environment running, run python3 tests/portal.py from the repository root for desktop and mobile navigation checks. The signed-in publisher journey uses tests/journey.py.
