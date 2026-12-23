# OpenNGC

`NGC.csv.gz` and `addendum.csv.gz` are gzipped copies of `database_files/NGC.csv` and
`database_files/addendum.csv` from [OpenNGC](https://github.com/mattiaverga/OpenNGC) by Mattia
Verga, release **v20260501**, unmodified. OpenNGC is licensed under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/); these files are distributed under
the same licence.

To update, replace both files from a newer release tag and change the version above:

```sh
for f in NGC.csv addendum.csv; do
  curl -sf "https://raw.githubusercontent.com/mattiaverga/OpenNGC/<tag>/database_files/$f" | gzip -9n > "$f.gz"
done
```
