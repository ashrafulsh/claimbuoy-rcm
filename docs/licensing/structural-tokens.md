# Fixed switches that are real

Some short codes decide how a file is read. Without them no program could open it, so they are the real ones. Each was read in a public document of CMS or of a Medicaid agency; [schema-sources.md](schema-sources.md) lists the documents. The words in the column "Use" are ours.

All other codes in the repository, such as reasons of adjustments, claim status, procedures and diagnoses, are invented and start with `ZZ`.

| Place | Switch | Use | Source | Page |
|---|---|---|---|---|
| ISA01, ISA03 | `00` | no access data | CMS-837P | 1 |
| ISA05, ISA07 | `ZZ` | name agreed between the partners | CMS-837P | 1 |
| ISA12 | `00501` | version of the envelope | CMS-837P | 1 |
| ISA15 | `T` | test file; the only value this product writes or accepts | CMS-837P | 1 |
| GS01 | `HC` | group of claims | CMS-837P | 1 |
| GS01 | `HP` | group of remittances | CMS-835 | 1 |
| GS01 | `HN` | group of claim answers | CMS-ACK | 21 |
| GS07 | `X` | responsible body of the version | CMS-837P | 1 |
| GS08, ST03 | `005010X222A1` | professional claim | CMS-837P | 1 |
| GS08, ST03 | `005010X221A1` | remittance | CMS-835 | 1 |
| GS08, ST03 | `005010X231` | syntax answer; the later form with `A1` is read as well | CMS-ACK | 64 |
| GS08, ST03 | `005010X214` | claim answer | CMS-ACK | 22 |
| BHT01, BHT02, BHT06 | `0019`, `00`, `CH` | a new batch of claims | CMS-837P | 2 |
| BHT01, BHT02, BHT06 | `0085`, `08`, `TH` | an answer to a batch | CMS-ACK | 22 |
| NM101 | `41` | sender | CMS-837P | 2 |
| NM101 | `40` | receiver | CMS-837P | 3 |
| NM101 | `85` | billing provider | CMS-837P | 4 |
| NM101 | `IL` | insured person | CMS-837P | 9 |
| NM101 | `PR` | payer | CMS-837P | 11 |
| NM101 | `QC` | patient | CMS-837P | 14 |
| NM101 | `82` | rendering provider | CMS-837P | 40 |
| NM102 | `1`, `2` | person, organisation | CMS-837P | 2 |
| NM108 | `46` | number of a trading partner | CMS-837P | 2 |
| NM108 | `XX` | NPI | CMS-837P | 5 |
| NM108 | `MI` | member number | CMS-837P | 10 |
| NM108 | `PI` | payer number | CMS-837P | 11 |
| PER01, PER03 | `IC`, `TE` | contact, telephone | CMS-837P | 3 |
| HL03 | `20` | level of the billing provider | CMS-837P | 4 |
| HL03 | `22` | level of the insured person | CMS-837P | 9 |
| HL03 | `23` | level of the patient | CMS-837P | 14 |
| HL03 | `20` | level of the payer | CMS-ACK | 23 |
| HL03 | `21` | level of the receiver | CMS-ACK | 25 |
| HL03 | `19` | level of the provider | CMS-ACK | 28 |
| HL03 | `PT` | level of the patient | CMS-ACK | 32 |
| HL04 | `0`, `1` | without and with a level below | CMS-837P | 9 |
| PRV01, PRV02 | `BI`, `PXC` | taxonomy of the billing provider | CMS-837P | 4 |
| PRV01 | `PE` | taxonomy of the rendering provider | CMS-837P | 40 |
| SBR01 | `P`, `S`, `T` | first, second, third payer | CMS-837P | 9 |
| SBR02 | `18` | the insured person is the patient | CMS-837P | 9 |
| REF01 | `EI` | tax number | CMS-837P | 5 |
| REF01 | `F8` | claim number of the payer | CMS-837P | 23 |
| REF01 | `G1` | authorization number | CMS-837P | 22 |
| REF01 | `6R` | our number of a line | CMS-837P | 67 |
| REF01 | `6R` | our number of a line, sent back | CMS-835 | 13 |
| REF01 | `1K` | claim number of the payer | CMS-ACK | 34 |
| REF01 | `FJ` | our number of a line, sent back | CMS-ACK | 38 |
| DMG01, DTP02 | `D8` | date with eight digits | CMS-837P | 10 |
| DTP01 | `472` | day of service | CMS-837P | 63 |
| DTM01 | `150`, `472` | first day, day of service | CMS-835 | 12 |
| DTM01 | `405` | day the payer closed the file | CMS-835 | 3 |
| CLM05-2 | `B` | place of service | CMS-837P | 17 |
| CLM06, CLM08, CLM09 | `Y` | signature, assignment and release are on file | CMS-837P | 17 |
| CLM07 | `A` | accepts assignment | CMS-837P | 17 |
| HI01-1, HI02-1 | `ABK`, `ABF` | first and further diagnoses | CMS-837P | 28 |
| SV101-1, SV103 | `HC`, `UN` | procedure, units | CMS-837P | 57 |
| BPR01 | `I`, `H` | payment with notice, notice only | CMS-835 | 2 |
| BPR03 | `C` | money goes to the provider | CMS-835 | 2 |
| BPR04 | `ACH`, `CHK`, `NON` | transfer, cheque, no payment | CMS-835 | 2 |
| TRN01 | `1` | number of the payment | CMS-835 | 2 |
| N101, N103 | `PR`, `XX`, `PE` | payer, NPI, payee | CMS-835 | 3, 4 |
| CLP02 | `1`, `2`, `3`, `4`, `22` | paid as first, second, third payer; denied; taken back | CMS-835 | 6 |
| CAS01 | `CO`, `PR`, `OA` | who bears an adjustment | CMS-835 | 7 |
| PLB03-1 | `WO`, `FB`, `L6`, `72` | money moved outside of claims | CMS-835 | 14 |
| TA104 | `A`, `E`, `R` | envelope accepted, accepted with errors, refused | CMS-ACK | 64 |
| IK501, AK901 | `A`, `E`, `P`, `R` | accepted, with errors, partly, refused | CMS-ACK | 68 |
| STC03 | `WQ`, `U` | accepted, refused | CMS-ACK | 26 |
| GS01 | `HS`, `HB` | group of questions, group of answers about eligibility | HETS | 135, 136 |
| GS08, ST03 | `005010X279A1` | eligibility | HETS | 135, 136 |
| BHT01, BHT02 | `0022`, `13`, `11` | a question, an answer | DC-271 | 15, 20 |
| HL03 | `20`, `21`, `22` | payer, asking provider, insured person | DC-271 | 16, 17 |
| HL03, NM101 | `23`, `03` | a patient who is not the insured person | HI-271 | 14, 15 |
| NM101 | `1P` | asking provider | DC-271 | 17 |
| TRN01 | `1`, `2` | our number in a question, the same number in its answer | DC-271 | 17, 24 |
| DTP01 | `291` | day asked about | DC-271 | 18 |
| DTP01 | `307` | days on which the coverage is valid | DC-271 | 21 |
| DTP01 | `356`, `357` | first day, last day of an entry | GHP-271 | 22 |
| DTP02 | `RD8` | two dates with a hyphen | DC-271 | 26 |
| EB01 | `1`, `6` | active, inactive | HETS | 37, 38 |
| EB01 | `A`, `B`, `C` | share of the patient, amount for each visit, deductible | HETS | 42, 45 |
| EB01 | `G` | most that the patient pays | OH-271 | 29 |
| EB06 | `23`, `26` | the whole amount | HETS | 42, 45 |
| EB06 | `29` | what is left of an amount | HETS | 42 |
| EB02 | `IND` | for one person, not for a family | OH-271 | 29 |
| EB12 | `N` | outside of the network of the payer | OH-271 | 30 |
| AAA01, AAA03 | `N`, `Y` | the question is refused, with a reason | OH-271 | 28 |
| AAA03 | `75` | the insured person is not known | OH-271 | 28 |
| AAA03 | `67` | the patient is not known | IN-271 | 40 |
| GS01 | `HI` | group of questions and answers about authorizations | ESMD-278 | 12 |
| GS08, ST03 | `005010X217` | authorization | ESMD-278 | 12, 13 |
| BHT01, BHT02 | `0007`, `13`, `11` | a request, an answer | ESMD-278 | 31, 82 |
| HL03 | `20`, `21`, `22`, `EV`, `SS` | payer, asking provider, insured person, event, service | ESMD-278 | 39, 56 |
| NM101 | `X3`, `SJ` | who decides, who gives the service | ESMD-278 | 56, 57 |
| UM01, UM02 | `HS`, `I` | review of a service, first request | ESMD-278 | 39 |
| UM04 | `11`, `B` | place of service | ESMD-278 | 40, 57 |
| UM06 | `U` | level of service; seen in the examples, its meaning is not printed, we send it with an urgent request | ESMD-278 | 58, 122 |
| DTP01 | `AAH`, `472` | days of the event, days of a service | ESMD-278 | 40, 101 |
| HCR01 | `A1`, `A2`, `A3`, `A4`, `A6`, `C` | approved, approved in part, denied, not decided yet, changed, cancelled | ESMD-278 | 90 |
| HCR02, HCR03 | number, reason | number of the authorization, why it is denied or not decided | ESMD-278 | 90 |
| HCR03 | `0U` | waits for the decision | ESMD-278 | 90 |
| AAA01, AAA04 | `N`, `C` | not valid, correct it and send it again | ESMD-278 | 99 |

`GHP-271` is the eligibility guide of Medicare for group health plans, version 5.3 (https://www.cms.gov/Medicare/Coordination-of-Benefits-and-Recovery/Mandatory-Insurer-Reporting-For-Group-Health-Plans/Downloads/New-Downloads/MMSEA-111-270-271-Health-Care-Eligibility-Benefit-Inquiry.pdf), `HI-271` is the eligibility guide of Hawaii Medicaid (https://medquest.hawaii.gov/content/dam/formsanddocuments/resources/Provider-Resources/HI_270_271_v01_20110914.pdf, copy of web.archive.org), `IN-271` the one of the Indiana health department (https://www.in.gov/health/cshcs/files/ISDH_Companion_Guide_270-271V1_2.pdf), `OH-271` the one of Ohio Medicaid, version 1.11 (https://dam.assets.ohio.gov/image/upload/medicaid.ohio.gov/Providers/MITS/HIPAA%205010%20Implementation/CompanionGuide/Ohio270-271.pdf).
