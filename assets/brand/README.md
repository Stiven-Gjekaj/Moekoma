# Moekoma brand assets

This folder holds the logo, the banner, and the app icon.

## Design

The mark of Asabunko: a girl reads a manga. The open book hides her face up
to the eyes. A green morning sun is behind her, and a green tag on the book
says 漫画 (manga). Moekoma has the green in place of the red of Asabunko.

## Colours

| Name | Hex | Use |
| --- | --- | --- |
| Green | `#3DD68C` | The sun, the tag, and the star of the banner. The accent of the dark look. |
| Deep green | `#1A6B43` | The accent of the paper look, for contrast. |
| Cream | `#FBF4ED` | The lines of the girl, the book, and the word. |
| Black | `#000000` | The background of the icon. |

## Files

| File | Use |
| --- | --- |
| `logo-full.svg` | The full logo with the word "moekoma", on a transparent background. It is the source of all the other files. The banner of the README on a dark page. |
| `logo-full-light.svg` | The full logo with a black word and a thin black line around the mark, on a transparent background. The banner of the README on a light page. |
| `mark.svg` | The mark with no word. |
| `logo-full.png` | The full logo as an image. |
| `icon-1024.png`, `icon-512.png` | The icon, the mark on black. |
| `mark.png` | The mark on black, for the empty screens. |
| `render.swift` | Makes all the other files, and the launcher icons of the app. |

To change a color, open `logo-full.svg` in a text editor. The `<style>` block
at the top has one line for each part, for example `#sun`, `#label`, and
`#wordmark`. Change the `fill` of that line.

Then make the files again in this folder. The script needs macOS:

```
swift render.swift
```

The script also writes `drawable-nodpi/mark.png` and the `mipmap-*` folders in
`app/src/main/res`.
