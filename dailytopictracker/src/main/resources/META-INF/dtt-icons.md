# Daily Topic Tracker icons

The icon picker uses local assets for topic, category and category group icons.

| Set | Bundled package | License |
| --- | --- | --- |
| Font Awesome Free Solid | `org.webjars:font-awesome:6.7.2` | SIL OFL 1.1 for the webfont, CC BY 4.0 for standalone icon artwork, MIT for code. [Upstream license](https://github.com/FortAwesome/Font-Awesome/blob/6.7.2/LICENSE.txt) |
| Tabler Icons (outline and filled) | `org.webjars.npm:tabler__icons:3.53.0` | MIT, © 2020–2026 Paweł Kuna. [Upstream license](https://github.com/tabler/tabler-icons/blob/main/LICENSE) |
| Boxicons (regular and solid) | `org.webjars.npm:boxicons:2.1.4` | MIT, © 2015–2021 Aniket Suvarna. [Upstream project](https://github.com/box-icons/boxicons) |
| Twemoji Color | `org.webjars.npm:github-com-jdecked-twemoji:14.1.0` | Unmodified graphics © Twitter, Inc. and other contributors, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Package code is MIT. [Upstream release](https://github.com/jdecked/twemoji/tree/v14.1.0) |
| Icons8 Flat Color Icons | `org.webjars.npm:flat-color-icons:1.1.0` | MIT option for the open Flat Color Icons pack. [Upstream license](https://github.com/icons8/flat-color-icons/blob/master/LICENSE.md) |
| Bootstrap Icons | `org.webjars.npm:bootstrap-icons:1.13.2` | MIT. [Upstream license](https://github.com/twbs/icons/blob/main/LICENSE) |
| Google Material Icons (filled) | `org.webjars.npm:material-icons:1.13.2` | Apache-2.0. DTT uses the local Google Material Icons font. [Upstream license](https://github.com/google/material-design-icons/blob/master/LICENSE) |
| CoreUI Icons Free | `org.webjars.npm:coreui__icons:3.0.1` | Icons CC BY 4.0, fonts SIL OFL 1.1, code MIT. [Upstream license](https://coreui.io/icons/license/) |
| Food Icon Pack Classic | 743 SVGs in `icon-packs/food-classic.zip` | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), © Michael Bollin. Icons by [Food Icon Pack](https://foodiconpack.com/). [Source and notice](https://github.com/michaelbollin/food-icons/tree/4f1b6ee602b0f038f7b897cd09b17629478ac7bd) |
| Microsoft Fluent Emoji · Flat Color | 408 SVGs in `icon-packs/fluent-flat.zip` | MIT, © Microsoft Corporation. [Source and notice](https://github.com/microsoft/fluentui-emoji/tree/1ffb34c752ecf5d402f04cfb4b392c77f57c54bc) |

The Twemoji notice follows below. The other WebJars carry their license notices. The picker uses CoreUI's general-purpose Free SVGs. Icons8's separate online Color gallery has its own [licensing terms](https://icons8.com/license).

## Food Icon Pack Classic and Fluent Emoji

The bundles contain the original SVG bytes and each upstream license notice. The Classic outline pack contains the ingredients, dishes, beverages and utensils categories. Fluent uses the Flat variant for Food & Drink, Objects and selected buildings. The picker can search English names and keywords, plus Turkish aliases for common items such as elma, süpürge and bulaşık.

To rebuild both bundles, check out the pinned sources from the table in separate local directories and run:

```text
python dailytopictracker/tools/bundle-icon-packs.py path/to/food-icons path/to/fluentui-emoji
```

## Add a custom icon

1. Create a `custom-icons` directory in the folder from which Daily Topic Tracker runs, usually next to `daily-topic-tracker.jar`. To use another directory, set `dtt.icons.custom-directory` in the external `application.properties`.
2. Copy a regular SVG, PNG or WebP file of up to 256 KiB into that directory. Use a lowercase ASCII file name with letters, digits and hyphens, such as `morning-coffee.svg`. A square canvas with a transparent background works well. Keep any attribution for your own files alongside them.
3. In a topic, category or category group form, reopen the **Icon** picker, select the **Custom** set and choose your file. Save the form. Files added to the existing directory are available without restarting or rebuilding.

The database stores the file's key, for example `custom:morning-coffee.svg`. Keep the file name stable and copy the custom directory when moving the database to another installation.

## Twemoji notice

See the [upstream graphics license](https://github.com/jdecked/twemoji/blob/v14.1.0/LICENSE-GRAPHICS) for Twemoji artwork. Daily Topic Tracker uses the original SVGs.

```text
MIT License

Copyright (c) 2021 Twitter

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
