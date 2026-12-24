# Licensing of the file formats

This folder says what the public repository contains about the X12 file formats, where it was read, and what it leaves out. It describes what was done. It is not legal advice.

## Position of this project

- The product reads and writes files in the X12 005010 layout, because health plans in the United States must accept them. The word X12 only says what the files are. This project is not made, checked or endorsed by X12.
- X12 claims copyright in its standards and implementation guides. No such guide was bought, opened, quoted or used for this project, and no X12 licence was signed.
- The schemas are our own work. They hold positions, lengths and fixed switches that the United States government prints in public documents, and nothing else. [schema-sources.md](schema-sources.md) names the page for each position, [structural-tokens.md](structural-tokens.md) for each switch.
- Loops carry our own names, such as `CB-CLAIM`. The schemas contain no descriptions and no names of elements.

## What is not in this repository

| Left out | What is there instead |
|---|---|
| implementation guides and any sentence from them | the table of public pages |
| lists of adjustment reasons, remarks, claim status codes and service types | invented codes that start with `ZZ` |
| procedure codes of the American Medical Association | invented codes that start with `ZZ` |
| diagnosis codes in test files | invented codes that start with `ZZ` |

A company that uses the product brings its own licences and loads its own code lists.

## Tests that hold this line

- `SchemaSourceTest`: every segment, position and length in a schema has a row with a public page.
- `NoLicensedTextTest`: no file of the library or of this folder shares five words in a row with the descriptions inside the imsweb parser, which stands on the test class path only.
- `scripts/check.sh` fails if the imsweb parser reaches a class path outside of tests.

## The imsweb parser

`com.imsweb:x12-parser` 1.17 (BSD 3-clause) reads the files of our writer as a second opinion. It answers yes or no. None of its maps, names or comments was copied.

## If you hold the rights

Open an issue in this repository. The schemas are loaded from one folder and can be replaced without a change of the code.
