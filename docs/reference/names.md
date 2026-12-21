# Short names

This page lists the short forms that the commands accept for object types and properties. The letter
case does not matter. `bacnet describe` gives the same lists in JSON.
`bacnet describe --output md --page names` writes this page.

## Object types

An object is the type and the instance: `analog-input,1`, `analog-input:1`, `ai:1`, `AI1` or `0,1`. It
can also be the Object_Name of the object, in quotes when it has spaces.

| Short form | Object type |
|---|---|
| `ac` | `access-credential` |
| `ad` | `access-door` |
| `ae` | `alert-enrollment` |
| `ai` | `analog-input` |
| `al` | `audit-log` |
| `ao` | `analog-output` |
| `ap` | `access-point` |
| `au` | `access-user` |
| `av` | `analog-value` |
| `az` | `access-zone` |
| `bi` | `binary-input` |
| `blo` | `binary-lighting-output` |
| `bo` | `binary-output` |
| `bv` | `binary-value` |
| `cdi` | `credential-data-input` |
| `ct` | `color-temperature` |
| `cv` | `characterstring-value` |
| `dev` | `device` |
| `e` | `escalator` |
| `ee` | `event-enrollment` |
| `eg` | `elevator-group` |
| `el` | `event-log` |
| `f` | `file` |
| `g` | `group` |
| `gg` | `global-group` |
| `iv` | `integer-value` |
| `lav` | `large-analog-value` |
| `lc` | `load-control` |
| `lo` | `lighting-output` |
| `lsp` | `life-safety-point` |
| `lsz` | `life-safety-zone` |
| `mi` | `multi-state-input` |
| `mo` | `multi-state-output` |
| `msi` | `multi-state-input` |
| `mso` | `multi-state-output` |
| `msv` | `multi-state-value` |
| `mv` | `multi-state-value` |
| `nc` | `notification-class` |
| `nf` | `notification-forwarder` |
| `np` | `network-port` |
| `ns` | `network-security` |
| `ov` | `octetstring-value` |
| `p` | `program` |
| `pc` | `pulse-converter` |
| `piv` | `positive-integer-value` |
| `sv` | `structured-view` |
| `t` | `timer` |
| `tl` | `trend-log` |
| `tlm` | `trend-log-multiple` |
| `vpv` | `vendor-proprietary-value` |

## Properties

A property is its standard name (`present-value`), a short form below, or its number.

| Short form | Property |
|---|---|
| `desc` | `description` |
| `name` | `object-name` |
| `oos` | `out-of-service` |
| `pa` | `priority-array` |
| `pv` | `present-value` |
| `rd` | `relinquish-default` |
| `sf` | `status-flags` |
