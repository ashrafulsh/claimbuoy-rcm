# Where each position comes from

The schema files in `libs/x12/src/main/resources/x12/005010` say which elements a segment has, in which order, and how long each may be. Every number in them was read in a public document: of the Centers for Medicare & Medicaid Services (CMS), an agency of the United States government, or of a Medicaid agency.

| Key | Document | Address |
|---|---|---|
| CMS-837P | Professional claim, 4010A1 to 5010A1, side by side | https://www.cms.gov/files/document/professionalclaim4010a1to5010a1pdf |
| CMS-835 | Remittance, 4010A1 to 5010A1, side by side | https://www.cms.gov/files/document/remittance4010a1to5010a1pdf |
| CMS-ACK | Transmittal R633OTN with the acknowledgement edits | https://www.cms.gov/Regulations-and-Guidance/Guidance/Transmittals/downloads/R633OTN.pdf |
| HETS | Medicare eligibility guide, version 15-1 | https://www.cms.gov/files/document/hets2026-2-hets-270-271-companion-guide-v15-1.pdf |
| DC-271 | District of Columbia Medicaid, eligibility guide 1.1, published by its contractor | https://www.gainwelltechnologies.com/wp-content/uploads/2025/07/DC_270_271-Eligibility-Inquiry-and-Response-Companion-Guide-v1.1.pdf |
| NV-271 | Nevada Medicaid, eligibility guide | https://www.medicaid.nv.gov/Downloads/provider/Health_Care_Elig_Benefit_Inquiry_Information_Response_(270-271).pdf |
| ESMD-278 | Prior authorization request and answer to the Medicare esMD system, version 19.0 | https://www.cms.gov/files/document/esmd-x12n-278-companion-guide.pdf |

Read on 2026-12-23 to 2026-12-25; the guide of Nevada in the copy of web.archive.org. Page numbers count the pages of the PDF file.

How to read a row: `05-2 1-2` is the second part of the fifth element, one to two characters long. Where a document prints more than one length for the same position, the schema takes the widest.

An element the product does not use, and for which no length was looked up, has the type `UNUSED` in the schema and no entry here. The free text of a payer has the type `UNMEASURED`: no public document that we found prints its length, so the schema takes whatever the limit of the reader allows.

A row with two keys names a page in each document, in the order of the keys. Nevada prints the length of `EB08` and the shorter form of `EQ01`. No page prints a length for `EB12`, which has one letter in the examples, so it has the wide type of unused positions.

The question and the answer about eligibility (`270`, `271`) have no second opinion of imsweb: version 1.17 has no map of them for 005010.

No public document that we found prints a length for an element of `UM` or `HCR`, so they have the type `UNMEASURED` too. One schema file, `278`, serves the question and the answer about an authorization: both have the same set and the same version, and `BHT02` tells them apart.

The question and the answer about the status of a claim (`276`, `277`) use the same segments as the acknowledgement of a claim, so their lengths were read in the same places.

`SchemaSourceTest` compares this table with the schema files in both directions. A segment, a position or a length without a row fails the build.

| Pack | Segment | Positions and lengths | Source | Pages |
|---|---|---|---|---|
| 837P | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8, 06 2-2 | CMS-837P | 2 |
| 837P | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-837P | 2, 3, 4 |
| 837P | PER | 01 2-2, 02 1-60, 03 2-2, 04 1-256 | CMS-837P | 3, 6, 11 |
| 837P | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-837P | 3, 4, 8 |
| 837P | PRV | 01 1-3, 02 2-3, 03 1-50 | CMS-837P | 4, 39, 40 |
| 837P | SBR | 01 1-1, 02 2-2, 03 1-50, 04 1-60, 05 1-3, 06 1-1, 07 1-1, 08 2-2, 09 1-2 | CMS-837P | 9, 45, 46 |
| 837P | PAT | 01 2-2 | CMS-837P | 9, 14 |
| 837P | N3 | 01 1-55, 02 1-55 | CMS-837P | 5, 7, 8 |
| 837P | N4 | 01 2-30, 02 2-2, 03 3-15 | CMS-837P | 5, 7, 8 |
| 837P | REF | 01 2-3, 02 1-50 | CMS-837P | 2, 5, 6 |
| 837P | DMG | 01 2-3, 02 1-35, 03 1-1 | CMS-837P | 10, 15, 48 |
| 837P | CLM | 01 1-38, 02 1-18, 03 1-2, 04 1-2, 05-1 1-2, 05-2 1-2, 05-3 1-1, 06 1-1, 07 1-1, 08 1-1, 09 1-1 | CMS-837P | 16, 17 |
| 837P | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-837P | 18, 19, 20 |
| 837P | HI | 01-1 1-3, 01-2 1-30, 02-1 1-3, 02-2 1-30, 03-1 1-3, 03-2 1-30, 04-1 1-3, 04-2 1-30, 05-1 1-3, 05-2 1-30, 06-1 1-3, 06-2 1-30, 07-1 1-3, 07-2 1-30, 08-1 1-3, 08-2 1-30, 09-1 1-3, 09-2 1-30, 10-1 1-3, 10-2 1-30, 11-1 1-3, 11-2 1-30, 12-1 1-3, 12-2 1-30 | CMS-837P | 28, 29, 30 |
| 837P | LX | 01 1-6 | CMS-837P | 57 |
| 837P | SV1 | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 02 1-18, 03 2-2, 04 1-15, 05 1-2, 06 1-2, 07-1 1-2, 07-2 1-2, 07-3 1-2, 07-4 1-2 | CMS-837P | 57, 58 |
| 835 | BPR | 01 1-2, 02 1-18, 03 1-1, 04 3-3, 05 1-10, 06 2-2, 07 3-12, 08 1-3, 09 1-35, 10 10-10, 11 9-9, 12 2-2, 13 3-12, 14 1-3, 15 1-35, 16 8-8 | CMS-835 | 2 |
| 835 | TRN | 01 1-2, 02 1-50, 03 10-10, 04 1-30 | CMS-835 | 2 |
| 835 | REF | 01 2-3, 02 1-50, 03 1-80 | CMS-835 | 2, 3, 5 |
| 835 | DTM | 01 3-3, 02 8-8 | CMS-835 | 3, 10, 11 |
| 835 | N1 | 01 2-3, 02 1-60, 03 1-2, 04 2-80 | CMS-835 | 3, 4 |
| 835 | N3 | 01 1-55, 02 1-55 | CMS-835 | 3, 4 |
| 835 | N4 | 01 2-30, 02 2-2, 03 3-15, 04 2-3 | CMS-835 | 3, 4 |
| 835 | PER | 01 2-2, 02 1-60, 03 2-2, 04 1-256, 05 2-2, 06 1-256, 07 2-2, 08 1-256, 09 1-20 | CMS-835 | 3, 4, 11 |
| 835 | LX | 01 1-6 | CMS-835 | 5 |
| 835 | CLP | 01 1-38, 02 1-2, 03 1-18, 04 1-18, 05 1-18, 06 1-2, 07 1-50, 08 1-2, 09 1-1, 10 1-2, 11 1-4, 12 1-15, 13 1-10, 14 1-1 | CMS-835 | 6, 7 |
| 835 | CAS | 01 1-2, 02 1-5, 03 1-18, 04 1-15, 05 1-5, 06 1-18, 07 1-15, 08 1-5, 09 1-18, 10 1-15, 11 1-5, 12 1-18, 13 1-15, 14 1-5, 15 1-18, 16 1-15, 17 1-5, 18 1-18, 19 1-15 | CMS-835 | 7, 12, 13 |
| 835 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-835 | 7, 8, 9 |
| 835 | AMT | 01 1-3, 02 1-18 | CMS-835 | 11, 14 |
| 835 | SVC | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 01-7 1-80, 01-8 1-48, 02 1-18, 03 1-18, 04 1-48, 05 1-15, 06-1 2-2, 06-2 1-48, 06-3 2-2, 06-4 2-2, 06-5 2-2, 06-6 2-2, 06-7 1-80, 06-8 1-48, 07 1-15 | CMS-835 | 12 |
| 835 | LQ | 01 1-3, 02 1-30 | CMS-835 | 14 |
| 835 | PLB | 01 1-50, 02 8-8, 03-1 2-2, 03-2 1-50, 04 1-18, 05-1 2-2, 05-2 1-50, 06 1-18, 07-1 2-2, 07-2 1-50, 08 1-18, 09-1 2-2, 09-2 1-50, 10 1-18, 11-1 2-2, 11-2 1-50, 12 1-18, 13-1 2-2, 13-2 1-50, 14 1-18 | CMS-835 | 14, 15 |
| 999 | AK1 | 01 2-2, 02 1-9, 03 1-12 | CMS-ACK | 65 |
| 999 | AK2 | 01 3-3, 02 4-9, 03 1-35 | CMS-ACK | 65 |
| 999 | IK3 | 01 2-3, 02 1-10, 03 1-4, 04 1-3 | CMS-ACK | 65 |
| 999 | CTX | 01-1 1-35, 01-2 1-35, 02 2-3, 03 1-10, 04 1-4, 05-1 1-2, 05-2 1-2, 05-3 1-4, 06-1 1-4, 06-2 1-4 | CMS-ACK | 65, 66, 67 |
| 999 | IK4 | 01-1 1-2, 01-2 1-2, 01-3 1-4, 02 1-4, 03 1-3, 04 1-99 | CMS-ACK | 67 |
| 999 | IK5 | 01 1-1, 02 1-3, 03 1-3, 04 1-3, 05 1-3, 06 1-3 | CMS-ACK | 68 |
| 999 | AK9 | 01 1-1, 02 1-6, 03 1-6, 04 1-6, 05 1-3, 06 1-3, 07 1-3, 08 1-3, 09 1-3 | CMS-ACK | 68 |
| 277CA | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8, 06 2-2 | CMS-ACK | 22 |
| 277CA | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-ACK | 22, 23, 25 |
| 277CA | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-ACK | 23, 25, 28 |
| 277CA | TRN | 01 1-2, 02 1-50 | CMS-ACK | 23, 24, 25 |
| 277CA | STC | 01-1 1-30, 01-2 1-30, 01-3 2-3, 01-4 1-3, 02 8-8, 03 1-2, 04 1-18, 05 1-18, 06 8-8, 07 3-3, 08 8-8, 09 1-16, 10-1 1-30, 10-2 1-30, 10-3 2-3, 10-4 1-3, 11-1 1-30, 11-2 1-30, 11-3 2-3, 11-4 1-3, 12 1-264 | CMS-ACK | 26, 27, 29 |
| 277CA | REF | 01 2-3, 02 1-50 | CMS-ACK | 30, 34, 35 |
| 277CA | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-ACK | 24, 35, 38 |
| 277CA | QTY | 01 2-2, 02 1-15 | CMS-ACK | 27, 31 |
| 277CA | AMT | 01 1-3, 02 1-18 | CMS-ACK | 27, 28, 31 |
| 277CA | SVC | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 01-7 1-80, 01-8 1-48, 02 1-18, 03 1-18, 04 1-48, 05 1-15, 07 1-15 | CMS-ACK | 35, 36 |
| 270 | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8 | CMS-837P | 2 |
| 270 | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-837P | 3, 4, 8 |
| 270 | TRN | 01 1-2, 02 1-50, 03 10-10, 04 1-50 | DC-271 | 17, 24 |
| 270 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-837P | 2, 3, 4 |
| 270 | REF | 01 2-3, 02 1-50 | CMS-837P | 2, 5, 6 |
| 270 | DMG | 01 2-3, 02 1-35, 03 1-1 | CMS-837P | 10, 15, 48 |
| 270 | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-837P | 18, 19, 20 |
| 270 | EQ | 01 1-3, 02-1 2-2, 02-2 1-48 | DC-271, NV-271 | 19, 41 |
| 271 | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8 | CMS-837P | 2 |
| 271 | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-837P | 3, 4, 8 |
| 271 | TRN | 01 1-2, 02 1-50, 03 10-10, 04 1-50 | DC-271 | 17, 24 |
| 271 | AAA | 01 1-1, 03 2-2, 04 1-1 | DC-271 | 21, 22, 23, 25 |
| 271 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-837P | 2, 3, 4 |
| 271 | REF | 01 2-3, 02 1-50 | CMS-837P | 2, 5, 6 |
| 271 | DMG | 01 2-3, 02 1-35, 03 1-1 | CMS-837P | 10, 15, 48 |
| 271 | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-837P | 18, 19, 20 |
| 271 | EB | 01 1-2, 02 3-3, 03 1-2, 04 1-3, 05 1-50, 06 1-2, 07 1-18, 08 1-10, 13-1 2-2, 13-2 1-48 | DC-271, NV-271 | 26, 45 |
| 271 | MSG | none printed | HETS | 36 |
| 278 | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8, 06 2-2 | CMS-837P | 2 |
| 278 | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-837P | 3, 4, 8 |
| 278 | TRN | 01 1-2, 02 1-50, 03 10-10, 04 1-50 | DC-271 | 17, 24 |
| 278 | AAA | 01 1-1, 03 2-2, 04 1-1 | DC-271 | 21, 22, 23, 25 |
| 278 | UM | none printed | ESMD-278 | 39 |
| 278 | HCR | none printed | ESMD-278 | 90 |
| 278 | REF | 01 2-3, 02 1-50 | CMS-837P | 2, 5, 6 |
| 278 | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-837P | 18, 19, 20 |
| 278 | SV1 | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 02 1-18, 03 2-2, 04 1-15, 05 1-2, 06 1-2, 07-1 1-2, 07-2 1-2, 07-3 1-2, 07-4 1-2 | CMS-837P | 57, 58 |
| 278 | MSG | none printed | HETS | 36 |
| 278 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-837P | 2, 3, 4 |
| 278 | DMG | 01 2-3, 02 1-35, 03 1-1 | CMS-837P | 10, 15, 48 |
| 276 | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8, 06 2-2 | CMS-ACK | 22 |
| 276 | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-ACK | 22, 23, 25 |
| 276 | DMG | 01 2-3, 02 1-35, 03 1-1 | CMS-837P | 10, 15, 48 |
| 276 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-ACK | 23, 25, 28 |
| 276 | TRN | 01 1-2, 02 1-50 | CMS-ACK | 23, 24, 25 |
| 276 | REF | 01 2-3, 02 1-50 | CMS-ACK | 30, 34, 35 |
| 276 | AMT | 01 1-3, 02 1-18 | CMS-ACK | 27, 28, 31 |
| 276 | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-ACK | 24, 35, 38 |
| 276 | SVC | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 01-7 1-80, 01-8 1-48, 02 1-18, 03 1-18, 04 1-48, 05 1-15, 07 1-15 | CMS-ACK | 35, 36 |
| 277 | BHT | 01 4-4, 02 2-2, 03 1-50, 04 8-8, 05 4-8, 06 2-2 | CMS-ACK | 22 |
| 277 | HL | 01 1-12, 02 1-12, 03 1-2, 04 1-1 | CMS-ACK | 22, 23, 25 |
| 277 | NM1 | 01 2-3, 02 1-1, 03 1-60, 04 1-35, 05 1-25, 06 1-10, 07 1-10, 08 1-2, 09 2-80 | CMS-ACK | 23, 25, 28 |
| 277 | PER | 01 2-2, 02 1-60, 03 2-2, 04 1-256, 05 2-2, 06 1-256, 07 2-2, 08 1-256, 09 1-20 | CMS-835 | 3, 4, 11 |
| 277 | TRN | 01 1-2, 02 1-50 | CMS-ACK | 23, 24, 25 |
| 277 | STC | 01-1 1-30, 01-2 1-30, 01-3 2-3, 01-4 1-3, 02 8-8, 03 1-2, 04 1-18, 05 1-18, 06 8-8, 07 3-3, 08 8-8, 09 1-16, 10-1 1-30, 10-2 1-30, 10-3 2-3, 10-4 1-3, 11-1 1-30, 11-2 1-30, 11-3 2-3, 11-4 1-3, 12 1-264 | CMS-ACK | 26, 27, 29 |
| 277 | REF | 01 2-3, 02 1-50 | CMS-ACK | 30, 34, 35 |
| 277 | DTP | 01 3-3, 02 2-3, 03 1-35 | CMS-ACK | 24, 35, 38 |
| 277 | SVC | 01-1 2-2, 01-2 1-48, 01-3 2-2, 01-4 2-2, 01-5 2-2, 01-6 2-2, 01-7 1-80, 01-8 1-48, 02 1-18, 03 1-18, 04 1-48, 05 1-15, 07 1-15 | CMS-ACK | 35, 36 |
