# Sky images

Survey images of the sky, one per position, served as static files. The app shows them in its
field-of-view preview, zooming, panning and rotating each one on the phone (app ADR 0018).

## Where they are

```
https://storage.googleapis.com/astroplanner-sky-images/<path>
```

`<path>` is `<survey>/<field>deg/<ra>_<dec>.jpg`, for example `dss2color/5deg/202.4696_47.1952.jpg`.

| Part | Meaning |
|---|---|
| `<survey>` | `dss2color`: DSS2 colour (`CDS/P/DSS2/color`), the images the app shows. `dss2red`: DSS2 red plates (`CDS/P/DSS2/red`), the first images made, kept |
| `<field>` | Field size in whole degrees: `5` |
| `<ra>` | J2000 right ascension in **degrees**, in [0, 360) |
| `<dec>` | J2000 declination in degrees, in [−90, 90] |

A different survey or field size gets a different path; an image at a path never changes.

## Writing a position

The app and the image job must produce identical paths, so both follow this rule exactly:

1. Right ascension in degrees is the catalog's right ascension in hours multiplied by 15, in
   double precision.
2. A right ascension outside [0, 360) is wrapped into it; one already inside is used as is.
3. Each number is written with exactly **four decimals**, rounded **half away from zero**, with
   `.` as the decimal point.
4. A value that rounds to zero has no minus sign (`0.0000`, never `-0.0000`).
5. A right ascension that rounds to `360.0000` is written `0.0000`.

### Test vectors

| RA (°) | Dec (°) | Path |
|---|---|---|
| 202.4696 | 47.1952 | `dss2color/5deg/202.4696_47.1952.jpg` |
| 83.8187 | −5.3897 | `dss2color/5deg/83.8187_-5.3897.jpg` |
| 10.00005 | −10.00005 | `dss2color/5deg/10.0001_-10.0001.jpg` |
| 0.0 | −0.00004 | `dss2color/5deg/0.0000_0.0000.jpg` |
| 359.99996 | 1.0 | `dss2color/5deg/0.0000_1.0000.jpg` |
| −0.5 | 1.0 | `dss2color/5deg/359.5000_1.0000.jpg` |
| 360.9 | 1.0 | `dss2color/5deg/0.9000_1.0000.jpg` |
| 5.0 | 90.0 | `dss2color/5deg/5.0000_90.0000.jpg` |
| M51, RA 13.497975 h | 47.1951667 | `dss2color/5deg/202.4696_47.1952.jpg` |

## The image

- JPEG, 3000 × 3000 pixels, in two field sizes:
  - `5deg`, 5° square, about 6″ per pixel, 1–2.5 MB: for long focal lengths (a C8's 1° frame).
  - `10deg`, 10° square, about 12″ per pixel, 0.4–3 MB: for short focal lengths, whose frame's
    diagonal does not fit 5° (a RedCat 61 with an APS-C camera, 4.5° × 3.0°, 5.4° across the
    corners), so it can turn freely with room to move. Example: `dss2color/10deg/202.4696_47.1952.jpg`.
    The workflow makes them with `images: wide-fields`, or with everything else under `images: all`.

  The app picks the size from the setup's frame and opens zoomed to the frame either way.
- Gnomonic (TAN) projection, north up and east left, centred exactly on the position in its path.
- Made with CDS hips2fits. `dss2color` uses the survey's own colour balance, unstretched: an asinh
  stretch brightens the joins between plates into visible rectangles. There is no fallback, since
  NASA SkyView's DSS is greyscale; a failed image is retried on the next run.
- `dss2red` used `stretch=asinh`, `min_cut=0.5%`, `max_cut=99.99%`, with NASA SkyView's DSS cut-out
  (log scaling, a lighter sky) as the fallback. The app's contrast control measures each image's
  sky level, so it handles both.
- An image is rejected, and the next source tried, if more than 2 % of it is flat (no noise): that
  is a field the survey's plates do not cover, filled with one grey level. If no source gives a
  complete image, there is no file at that path and the app keeps using SkyView for it.

## Hero images and thumbnails

Each catalog object also has a hero image, for the details screen, and a thumbnail, for the list,
framed to the object rather than at a fixed 5°:

```
<survey>/hero/<frame>arcmin/<ra>_<dec>.jpg   16:9, up to 1200 × 675 pixels
<survey>/thumb/<frame>arcmin/<ra>_<dec>.jpg      square, up to 400 × 400 pixels
```

- `<frame>` is the object's `frameArcmin` from the catalog (`specs/catalog-v2.md`), in whole
  arcminutes, 3 to 300. `<ra>` and `<dec>` are written as above.
- Example, M 51 (frame 24′): `dss2color/hero/24arcmin/202.4696_47.1952.jpg`.
- The hero is `<frame>` tall and 16/9 of that wide, so the object fits whatever its angle and the
  details screen's 16:9 picture is filled. One hips2fits cut-out, unstretched like the field images
  (hips2fits takes `fov` along the longer side: `<frame>` × 16/9).
- The thumbnail is the hero's centre square, `<frame>` a side, shrunk on the runner. A published
  thumbnail is never replaced.
- A hero is never finer than 0.4″ per pixel, about the most detail DSS holds: frames under 5′ get
  fewer pixels (a 3′ frame is 800 × 450). Finer cut-outs are enlarged so smoothly that their sky
  reads as missing plates. The app scales them up; the smallest objects look soft but recognisable.
- A hero is rejected if it is under 8 KB or more than 10 % flat. The limit is looser than the field
  images' 2 % because a 5° frame of dark sky shrunk to 1200 pixels measured 4 %; a gap in the
  plates measured 16 %.
- When the survey does not cover a field (every source returned a flat image), the result is
  `survey gap`: listed on the run's Summary page and as a warning, but it does not fail the run,
  since a rerun cannot change it. The app shows the drawn picture for that object. Any other
  problem (a timeout, a server error, an unreadable image) is `failed` and fails the run.
- The app shows the owner's own photo where there is one, and these otherwise.
- The **Sky images** workflow makes them with `images: heroes`, or with everything else under `images: all`.

## Responses

| Status | Meaning |
|---|---|
| 200 | The image. `Cache-Control: public, max-age=31536000, immutable`. |
| 404 | No image at this position yet. The app falls back to SkyView. |

The bucket cannot be listed.

## Attribution

`<survey>/ATTRIBUTION.txt` holds the credits for that survey's images, and the app's credits
screen shows the same text. DSS data and derived products are licensed CC BY-NC-SA 4.0
(https://archive.stsci.edu/dss/copyright.html): non-commercial use, with attribution, and these
processed images are offered under the same licence.
