# Daily Topic Tracker icons

The icon picker uses local assets for topic, category and category group icons.

| Set | Bundled package | License |
| --- | --- | --- |
| Font Awesome Free Solid | `org.webjars:font-awesome:6.7.2` | SIL OFL 1.1 for the webfont, CC BY 4.0 for standalone icon artwork, MIT for code. [Upstream license](https://github.com/FortAwesome/Font-Awesome/blob/6.7.2/LICENSE.txt) |
| Tabler Icons (outline and filled) | `org.webjars.npm:tabler__icons:3.53.0` | MIT, © 2020–2026 Paweł Kuna. [Upstream license](https://github.com/tabler/tabler-icons/blob/main/LICENSE) |
| Boxicons (regular and solid) | `org.webjars.npm:boxicons:2.1.4` | MIT, © 2015–2021 Aniket Suvarna. [Upstream project](https://github.com/box-icons/boxicons) |

Each WebJar includes the license text for its pinned version. The picker uses Tabler's general-purpose glyphs and the regular and solid Boxicons directories. Keep attribution and license notices with any icons you redistribute.

## Add a custom icon

1. Create a `custom-icons` directory in the folder from which Daily Topic Tracker runs, usually next to `daily-topic-tracker.jar`. To use another directory, set `dtt.icons.custom-directory` in the external `application.properties`.
2. Copy a regular SVG, PNG or WebP file of up to 256 KiB into that directory. Use a lowercase ASCII file name with letters, digits and hyphens, such as `morning-coffee.svg`. A square canvas with a transparent background works well. Keep any attribution for your own files alongside them.
3. In a topic, category or category group form, reopen the **Icon** picker, select the **Custom** set and choose your file. Save the form. Files added to the existing directory are available without restarting or rebuilding.

The database stores the file's key, for example `custom:morning-coffee.svg`. Keep the file name stable and copy the custom directory when moving the database to another installation.
