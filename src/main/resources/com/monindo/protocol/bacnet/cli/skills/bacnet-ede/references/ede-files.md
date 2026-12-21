# EDE files

An EDE set is a group of CSV files with one prefix, in one directory:

| File | Content |
|---|---|
| `PREFIX_EDE.csv` | The points: one row for each object of each device. |
| `PREFIX_StateTexts.csv` | The state texts of the binary and multi-state objects. |
| `PREFIX_Units.csv` | The engineering units used by the points. Optional. |
| `PREFIX_ObjTypes.csv` | The object types used by the points. Optional. |

## Main columns of the point file

| Column | Meaning |
|---|---|
| keyname | A key of the point, unique in the set. |
| device obj.-instance | The instance of the device. |
| object-name | The Object_Name. |
| object-type | The object type, as a number: 0 is analog-input. |
| object-instance | The instance of the object. |
| description | The Description. |
| present-value-default | The default value. |
| min-present-value, max-present-value | The range of the value. |
| settable | `Y`: a client may set the present value. `N`: a process of the device sets it. |
| supports COV | `Y`: the object supports COV notifications. `N`: it does not. |
| hi-limit, low-limit | The alarm limits. |
| state-text-reference | The row of the state texts of the object. |
| unit-code | The engineering unit, as a number. |
| vendor-specific-address | A free text of the supplier. |
| notification-class | The notification class of the alarms. Layout 2.3 only. |

The first rows of the point file are a header: the project name, the version of the point list, the date and the
author of the last change, and the version of the layout (2.0 to 2.3). A field can be empty. The fields are
separated by `;` and have no quotes. The files are UTF-8 by default; give `--charset` for another character set.
