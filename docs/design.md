# Design of the web pages

## Direction

A claim has to pass five stations before a date runs out: the visit, the claim, the payer, the payment, the patient. The people in a billing office open the program with one question: which claims drift before their date passes? So the list has the full width of the page, the client whose claims are shown is always named, and a buoy on a water line marks where you are. Orange means one thing only: time is running out.

![A worklist with filters, states and right-aligned amounts](gallery/worklist-1440.png)

The mark beside the name and the dot under the open page are the same sign. The passage of a claim through its five stations uses it too, and arrives with the first claim screen.

## Rules

1. Pages import components only from `web/src/ui`. ESLint refuses Ant Design, icon and chart imports anywhere else.
2. Colours, text sizes and layers exist only in `web/src/ui/theme.ts`. A test in `web/guards` finds them elsewhere.
3. Every pair of text and ground in the theme has a contrast of 4.5 to 1 or more. `theme.test.ts` computes it.
4. `good`, `warn` and `danger` mean a state, always with an icon and a word. `warn` is kept for a date that comes close. `primary` marks an action, a link or a selection.
5. The page never scrolls sideways. A wide table scrolls inside its own area.
6. Each route is its own chunk of at most 150 KiB gzipped, the frame at most 450 KiB. Charts load only on pages that show one. `npm --prefix web run bundle` checks it.

## The sign-in page

Keycloak serves this page, so it cannot use the components. `deploy/keycloak/theme` holds one style sheet and our own words. The style sheet repeats the values of the tokens, and `web/guards/sign-in-form.test.ts` fails when a colour is not one of them.

## Tokens

| Token | Value | For |
|---|---|---|
| `canvas` | `#F3F7F7` | page ground, table heads |
| `surface` | `#FFFFFF` | header, rows, drawers, dialogs |
| `ink` | `#13282D` | text, rule above a table |
| `muted` | `#4F6469` | second text, labels, table heads |
| `line` | `#D2DEE0` | rules between rows and columns, the water line |
| `edge` | `#788E94` | border of a control, 3 to 1 against its ground |
| `primary` | `#0B5D6B` | actions, links, the open page |
| `primaryDeep` | `#08434E` | the same under the pointer |
| `primaryTint` | `#E4F0F1` | ground of the open row |
| `good`, `warn`, `danger` | `#1F6B45`, `#A34A00`, `#B3261E` | states |

Text is Source Sans 3, served from our own address, with digits of equal width in tables. Text sizes are 13, 14, 16, 20 and 28 px, spaces 4, 8, 12, 16, 24 and 40 px.

## Parts

Start the gallery with `npm --prefix web run gallery` and open <http://127.0.0.1:21450/dev/ui>. It shows every part in every state with difficult data. It is not in the production build.

| Part | For |
|---|---|
| `AppFrame` | first line: areas, search, account. Second line: the client and the pages of the open area. Below 1024 px areas and pages become a menu; a second line with nothing in it is not drawn |
| `PageHeader` | title and the one main action of a page |
| `DataTable` | a list with typed columns; sort, page and open row live in the address. While the next answer loads, the old rows stay and are marked as busy |
| `FilterBar` | filters in the address; waits 300 ms after the last key |
| `StateView` | loading, empty, failed, not allowed, old data |
| `FormPage`, `FormField` | a form that shows the server's faults at their fields |
| `ConfirmAction` | only for what cannot be undone |
| `ButtonLink` | a link that looks like the main action, for a step that opens another page |
| `StatusTag`, `Amount`, `When`, `IdText` | one value, shown the same everywhere |
| `PartBoundary` | a part that fails does not take the page with it |

![States of a page on a phone](gallery/states-390.png)

![A form after the server refused it](gallery/refused-form-1440.png)

![A confirmation that names the object and the effect](gallery/confirmation-1440.png)

## Lists

A second list on the same page gets a `prefix`, so each keeps its own sort, page and open row in the address. The rows of one page address are never shown at another one. When the same address can show another client, give the page a `key` with the client, or the rows of the first client stay in view while the second one loads.

## Refused forms

`FormPage` reads a problem document (RFC 9457). For status 422 it expects one entry per fault:

```json
{
  "title": "Unprocessable Content",
  "status": 422,
  "detail": "Two fields need a change.",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "errors": [{ "pointer": "#/memberNumber", "detail": "Lakeshore Mutual has no member with this number." }]
}
```

`pointer` is a JSON pointer into the request body. Several faults of one field are shown together, and the topmost field gets the focus. A fault without a matching field joins the message above the form. Status 412 means that somebody else saved first; the form then offers the newer version and keeps the typed text until it is taken. A newer answer of the server fills only a form that nobody has typed in.

## Add a part

1. Look in the gallery first. A new part needs a case that no part covers.
2. Write its test in `web/src/ui`, see it fail, then write the part and export it from `index.ts`.
3. Add it to `web/src/gallery/Gallery.tsx` in every state, with a long name, another script, a large and a negative amount, and an unknown state.
4. Run `scripts/gallery.sh --update`. It takes the pictures in a pinned browser container, so they are the same on every machine. Look at each changed picture before you commit it.

`scripts/check.sh` compares the pictures, checks each page with axe and refuses a request to another address.
