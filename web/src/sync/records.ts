import { asInteger, asObject, JsonNumber, type JsonObject } from '../crypto/signed-json.ts'
import { FieldWrite, readClock, SetAddition } from '../shared/shared.mjs'

/** The last time a clock holds. Nothing said to be of then is read: no clock value would be left after it, and every device goes on from the latest it saw. */
const lastTime = '999999999999999'

/** The name under which a device keeps its own keys, beside the secrets of the sources: nothing is taken in for it. */
const keysOfADevice = 'source/device'

/** What starts the name of a secret, in a record of any type, known or not: it is a text, or nothing any more. */
const secretPrefix = 'secret/'

/** What the overlay merges. */
export type ReceivedRecords = { fields: FieldWrite[]; entries: SetAddition[] }

/** Those of `records`, from an entry of the journal or a backup, that this version can read. An object of neither form is left out, as every reader does. */
export function readRecords(records: unknown[]): ReceivedRecords {
  const objects = records.map(asObject).filter((one) => one !== null)
  return { fields: objects.map(asField).filter((one) => one !== null), entries: objects.map(asEntry).filter((one) => one !== null) }
}

function asField({ record, field, value, clock }: JsonObject): FieldWrite | null {
  const said = value instanceof JsonNumber ? signedInteger(value) : value
  if (said === undefined || (said !== null && typeof said !== 'string' && typeof said !== 'number')) return null
  if (typeof said === 'number' && typeof field === 'string' && field.startsWith(secretPrefix)) return null
  return isRecord(record) && typeof field === 'string' && isClock(clock) ? new FieldWrite(record, field, said, clock) : null
}

function asEntry({ record, element, tag, removedAt }: JsonObject): SetAddition | null {
  const time = asInteger(removedAt)
  if (removedAt !== null && (time === null || time >= Number(lastTime))) return null
  return isRecord(record) && typeof element === 'string' && isClock(tag) ? new SetAddition(record, element, tag, time) : null
}

/** Undefined for a number not written in digits alone, or that a browser cannot hold. */
function signedInteger({ text }: JsonNumber): number | undefined {
  const integer = /^-?[0-9]+$/.test(text) ? Number(text) : NaN
  // -0 is 0 to the other devices.
  return Number.isSafeInteger(integer) ? integer + 0 : undefined
}

const isRecord = (name: unknown): name is string => typeof name === 'string' && name !== keysOfADevice
const isClock = (text: unknown): text is string => typeof text === 'string' && !!readClock(text) && !text.startsWith(`${lastTime}:`)
