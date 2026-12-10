# QALIPSIS web application

Nuxt 4 / Vue 3 / TypeScript front-end of the QALIPSIS head. The commercial and cloud web applications extend it as a
Nuxt layer, so the conventions below apply to them as well.

## Development

```bash
npm install
npm run local         # Dev server with .env.local
npm run mock          # Dev server with .env.mock, against the mock server
npm run mock-server   # Standalone mock server
```

The sources are in `app/`; the build output goes to `build/`.

## Testability

The end-to-end tests select the elements as a user perceives them: by role, accessible name, label or placeholder.
Keep the following true when changing a component.

- **Form fields**: every control of the `form` components has its visible label as accessible name (`<label for>` for
  native inputs, `aria-labelledby` for the Headless UI list boxes), so it can be found with `getByLabel(<label>)`.
  The custom selects are Headless UI `Listbox` (button with `aria-haspopup="listbox"`, `listbox`, `option`); the
  auto-completes expose an input with the `combobox` role.
- **Icon-only buttons** are `<button type="button">` with an `aria-label` describing the action, completed by the name
  of the row when it acts on a row (`Actions of <name>`, `Delete <name>`, `Configure <scenario>`).
- **Row actions** may be hidden until the row is hovered, but only with `opacity-0`, never with `invisible` or
  `hidden`: they must stay reachable with the keyboard (`group-focus-within:opacity-100`).
- **Drawers and modals** (`BaseDrawer`, `BaseModal`) are `dialog`s named by their title.
- **Toasts** have the role `alert` for errors and `status` otherwise.
- **Sidebar entries** are links; the entry of the current page carries `aria-current="page"`.
- **Version**: the version of the web application is exposed as `<meta name="qalipsis-version">`.

### Test ids

Use `data-testid` only for the elements that have no meaningful accessible name (charts, tables of values, status
badges, containers to scope a search). Name them `<component>-<element>` in kebab-case, the component being the
folder of the Vue component. Elements repeated per row or item carry their key in `data-row-key`.

| Test id | Element |
|---|---|
| `row-<key>` (+ `data-row-key`) | Row of a `BaseTable`, keyed by the `row-key` of the table |
| `campaign-status` | Status badge of a campaign in the campaigns table |
| `campaign-chart` | Time-series chart of the campaign details |
| `campaign-statistic-chart` | Chart of the number of tests per day |
| `scenario-report` (+ `data-row-key` = scenario name) | Report of a scenario in the campaign details |
| `scenario-step` (+ `data-row-key` = step name) | Step of a scenario report |
| `scenario-meter-table` | Table of the meters of a scenario or a step |
| `scenario-status` | Status badge of a scenario or a step |
| `scenario-execution-steps`, `scenario-minions` | Execution and minion counters of a scenario |
| `report-chart`, `report-table` | Chart and table components of a report |

Add the new test ids to this table.
