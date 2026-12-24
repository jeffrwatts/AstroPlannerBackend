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

- JPEG, 3000 × 3000 pixels, 5° square: about 6″ per pixel, 1–2.5 MB.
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
