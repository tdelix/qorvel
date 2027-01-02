import { computed, signal, type ReadonlySignal } from '@preact/signals'
import type { Change } from '../changes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { readSummary } from '../home/vault-summary.ts'
import * as journal from '../journal-store.ts'
import { onLeft, onLocked } from '../leaving.ts'
import { isOfChild } from '../list/item-menu.ts'
import { chosenHere, keepProfile, profileToOpen } from '../list/profile-choice.ts'
import { readChoice } from '../saved.ts'
import type { Overlay } from '../shared/shared.mjs'
import { sendChanges, writtenOver } from '../sync/sending.ts'
import { isItsOwn } from './child-changes.ts'
import type { WordsPass } from './forgotten.ts'
import { isRightPin, type KeptPin } from './pin.ts'
import { detailOf, detailsOf, type ProfileDetail } from './profile-detail.ts'
import { withPin } from './profile-gestures.ts'
import { countTry, forgetTries, takeTryBack, waitLeft } from './tries.ts'
import { whosePin, type Guarded } from './whose-pin.ts'

// In a household with a child, whoever changes the vault from this site gives a PIN first, once per visit; what takes a protection away asks for that of the profile, each time. The profile of an adult who has
// a PIN is seen with that one alone, once per visit as well, and that of a child is not left without one. It keeps the screen and not the data: this browser has the key of the vault.
// What a screen writes goes by here, and by nothing else.

/** The change was not allowed: nothing was written, and the user knows why. */
export class NotAllowed extends Error {
  override readonly name = 'NotAllowed'

  constructor() {
    super('no PIN was given')
  }
}

/** Said by what makes a change, of one that is left undone as a child is held back from it, and not since there is no making it any more: the PIN is to be asked for. */
export class WaitsForPin extends NotAllowed {}

const opened = signal(false)
/** The visit that a pass was given in: one of a former visit is worth nothing. */
const visits = signal(0)
export const visitNow: ReadonlySignal<number> = visits
/** Whether a PIN was given in this visit. In memory alone: another page of this browser asks for its own. */
export const isOpened: ReadonlySignal<boolean> = opened
export const openVisit = (): void => void (opened.value = true)
/** The PINs that were given in this visit, by what is kept of them, but for a change that was made on the profile of a child, whose page it still is. */
const given = signal<ReadonlySet<string>>(new Set())
/** Whether there is something to lock again. */
export const isAnyGiven: ReadonlySignal<boolean> = computed(() => opened.value || given.value.size > 0)
const learn = (hashes: Iterable<string>): void => void (given.value = new Set([...given.peek(), ...hashes]))
/** Whoever chose `pin` on this page knows it. */
export function knowPin(state: Overlay, { hash }: KeptPin): void {
  if (!isChildHere(state)) learn([hash])
}
const childHere = (state: Overlay): string | null => {
  const here = profileToOpen(state.profiles)?.id
  return here !== undefined && isOfChild(state, here) ? here : null
}
const isChildHere = (state: Overlay): boolean => childHere(state) !== null
const isKnown = ({ pin }: ProfileDetail): boolean => pin !== null && given.value.has(pin.hash)
export function lockNow(): void {
  visits.value++
  opened.value = false
  if (given.peek().size > 0) given.value = new Set()
}
/** A page that nobody touched for this long, seen or not, is taken up by who knows whom. */
const longestIdleMillis = 10 * 60_000
const lookEveryMillis = 30_000
/** What tells that somebody is there. */
export const gestures = ['pointerdown', 'click', 'keydown', 'input', 'wheel', 'touchmove']

/** Ends the visit with the vault, once the page was left alone for long, when it is given to a child, and when another page of this browser locks or is given to a child. Gives what ends that. */
export function followVisit(): () => void {
  let touchedAt = Date.now()
  const look = () => {
    if (Math.abs(Date.now() - touchedAt) <= longestIdleMillis) return
    touchedAt = Date.now()
    lockNow()
  }
  // Before what is touched does anything: a timer may be late, after a sleep above all.
  const touch = () => {
    look()
    touchedAt = Date.now()
  }
  for (const gesture of gestures) document.addEventListener(gesture, touch, { capture: true, passive: true })
  document.addEventListener('visibilitychange', look)
  const looking = setInterval(look, lookEveryMillis)
  const endTaken = chosenHere.subscribe((id) => {
    if (id !== null && isAnyGiven.peek()) void lockForChild(id)
  })
  const follow = () => void followChild()
  // A page that the browser had put aside heard nothing meanwhile.
  for (const [target, event] of followed) target.addEventListener(event, follow)
  // Nor did one that is opened again, on the profile that it was on.
  follow()
  const endLocked = onLocked(lockNow)
  const endLeft = onLeft(() => {
    lockNow()
    asking.value?.answer(false)
  })
  return () => {
    for (const gesture of gestures) document.removeEventListener(gesture, touch, { capture: true })
    document.removeEventListener('visibilitychange', look)
    clearInterval(looking)
    for (const [target, event] of followed) target.removeEventListener(event, follow)
    endTaken()
    endLocked()
    endLeft()
  }
}

const followed = [
  [window, 'storage'],
  [window, 'pageshow'],
  [document, 'visibilitychange'],
] as const

/** Whether the browser was last given to another profile than that of this page. */
const isElsewhere = (): boolean => ![null, chosenHere.peek()].includes(readChoice('profile'))

const following = signal(isElsewhere())
/** Whether it is yet to be known if another page gave the browser to a child: nothing of the profile of this one is to be seen meanwhile. */
export const isFollowing: ReadonlySignal<boolean> = following
/** The last adult that the browser was found to be on, which hides nothing the next time. */
let adultElsewhere: string | null = null
let lastLook = 0

/** Takes the child that another page of this browser was given to. The profile of an adult that was chosen there is for that page: this one may be before a child. */
async function followChild(): Promise<void> {
  const look = ++lastLook
  const id = readChoice('profile')
  if (id !== null && isElsewhere()) {
    if (id !== adultElsewhere) following.value = true
    await takeChild(id)
  }
  // The later one knows better.
  if (look === lastLook) following.value = false
}

async function takeChild(id: string): Promise<void> {
  try {
    const its = detailOf(await journal.sharedState(), id)
    if (its?.isChild === false) adultElsewhere = id
    if (!its?.isChild) return
  } catch {
    // Of a vault that was left meanwhile, no page shows anything.
    return
  }
  asking.value?.answer(false)
  lockNow()
  keepProfile(id)
}

async function lockForChild(id: string): Promise<void> {
  try {
    if (!isOfChild(await journal.sharedState(), id)) return
  } catch (error) {
    console.warn('The profile that was chosen cannot be read', error)
  }
  lockNow()
}

/** Whether `profile` is one of a child that nobody gave the PIN for: it changes nothing of what the others see. */
export const isHeld = (overlay: Overlay, profile: string): boolean => !opened.value && isOfChild(overlay, profile)

/** What a change waits for: `none` when no PIN is known that could be given, which one that is still to come may be. */
type Need = 'nothing' | 'pin' | 'none'
function needOf(state: Overlay): Need {
  const profiles = detailsOf(state)
  if (profiles.some(({ pin }) => pin) && profiles.some(({ isChild }) => isChild)) return 'pin'
  return profiles.length === 0 || profiles.some(({ isChild }) => isChild) ? 'none' : 'nothing'
}

/** What a PIN that was given is worth: those that it is of, by what is kept of them, in one visit. */
export type Pass = { hashes: ReadonlySet<string>; visit: number }

/**
 * What is asked over the page: a PIN, of any profile unless it is one `of` some of them; or nothing, when it is only told that there is none, or that it may be
 * `missing`.
 */
export type Asking = { kind: 'pin' | 'none' | 'missing'; of: ProfileDetail[] | null; why: Why; answer(isGiven: boolean, pass?: Pass): void }
/** What the PIN is for: a change, a profile that it alone opens, or the way out of that of a child. */
type Why = 'change' | 'open' | 'leave'
const asking = signal<Asking | null>(null)
export const askingNow: ReadonlySignal<Asking | null> = asking
let underWay: Promise<Pass | null> | null = null

/** `opens` is whether the PIN lets the rest of the visit through as well. A PIN that comes in another visit than it was asked in is none. */
function askFor(state: Overlay, kind: Asking['kind'], of: ProfileDetail[] | null = null, opens = true, why: Why = 'change'): Promise<Pass | null> {
  // Two changes at once wait for one answer.
  underWay ??= new Promise<Pass | null>((resolve) => {
    const answer = (isGiven: boolean, pass: Pass = { hashes: new Set(), visit: visits.peek() }) => {
      underWay = asking.value = null
      if (!isGiven || pass.visit !== visits.peek()) return resolve(null)
      if (opens) openVisit()
      if (why !== 'change' || !isChildHere(state)) learn(pass.hashes)
      resolve(pass)
    }
    asking.value = { kind, of, why, answer }
  })
  return underWay
}

const ask = async (state: Overlay, kind: Asking['kind']): Promise<boolean> => (await askFor(state, kind)) !== null

/** Without any PIN, nothing keeps the site; but it may be among what did not come here yet. */
async function isAllowedAt(state: Overlay): Promise<boolean> {
  const need = needOf(state)
  if (need === 'nothing' || opened.value) return true
  if (need === 'pin') return ask(state, 'pin')
  return (await readSummary())?.isMissing ? ask(state, 'missing') : true
}

/** Whether a change may be made now, once the PIN was asked for if it is to be. */
export const allowed = async (): Promise<boolean> => opened.value || isAllowedAt(await journal.sharedState())

/** Whether `pass` is enough for `what` to be done with profile `id`, as it is now. */
export function isPassFor(state: Overlay, id: string, what: Guarded, pass: Pass): boolean {
  const whose = whosePin(state, id, what)
  return whose === null || (pass.visit === visits.peek() && whose.some(({ pin }) => pin !== null && pass.hashes.has(pin.hash)))
}

/** As `allowed`, for `what` to be done with profile `id`, which may ask for a PIN of its own: one alone is asked for, unless `former` is enough still. Null when it was not given. */
export async function passFor(id: string, what: Guarded, former?: Pass): Promise<Pass | null> {
  for (;;) {
    const state = await journal.sharedState()
    if (former && isPassFor(state, id, what, former) && (opened.value || needOf(state) !== 'pin')) return former
    const whose = whosePin(state, id, what)
    if (whose === null) return (await allowed()) ? { hashes: new Set(), visit: visits.peek() } : null
    // One that is asked for already may be of others.
    if (!underWay) return askFor(state, 'pin', whose, needOf(state) === 'pin')
    await underWay
  }
}

const isClosed = (profile: ProfileDetail): boolean => !profile.isChild && profile.pin !== null && !isKnown(profile)

/** Whether nothing of profile `id` is to be seen until its PIN is given: that of an adult who has one. That of a child has it for whoever leaves it. */
export function isShut(overlay: Overlay, id: string): boolean {
  const profile = detailOf(overlay, id)
  return profile !== null && isClosed(profile)
}

/** Asks for the PIN of one of those that `whose` gives, null for no need of any, unless it was given in this visit. */
async function isOneGiven(whose: (state: Overlay) => { of: ProfileDetail[]; why: Why } | null): Promise<boolean> {
  for (;;) {
    const state = await journal.sharedState()
    const its = whose(state)
    if (!its || its.of.some(isKnown)) return true
    // One that is asked for already may be of others.
    if (underWay) await underWay
    else if (!(await askFor(state, 'pin', its.of, needOf(state) === 'pin', its.why))) return false
  }
}

/** Opens what `isShut`, in the profile that this page is on or another one. Gives whether it is open. */
export const unlock = (id: string): Promise<boolean> =>
  isOneGiven((state) => {
    const its = detailOf(state, id)
    return its && isClosed(its) ? { of: [its], why: 'open' } : null
  })

/**
 * Has this browser be on profile `id`, once the PIN was given if it is to be: that of an adult who has one asks for it alone, whoever forgot it goes to another one; that of a child is
 * left with its own, or with that of any adult. Gives whether it is: nothing changes otherwise.
 */
export async function openProfile(id: string): Promise<boolean> {
  let wanted: ProfileDetail | null = null
  let isStuck = false
  const isGiven = await isOneGiven((state) => {
    const profiles = detailsOf(state)
    const here = profileToOpen(state.profiles)?.id
    wanted = profiles.find((one) => one.id === id) ?? null
    if (!wanted) return null
    if (isClosed(wanted)) return { of: [wanted], why: 'open' }
    if (here === undefined || here === id || !isOfChild(state, here)) return null
    const of = profiles.filter((one) => one.pin && (one.id === here || !one.isChild))
    isStuck = of.length === 0
    return isStuck ? null : { of, why: 'leave' }
  })
  if (!isGiven || !wanted || (isStuck && !(await allowed()))) return false
  if ((wanted as ProfileDetail).isChild && chosenHere.peek() !== id) lockNow()
  keepProfile(id)
  return true
}

/** As `allowed`, but for a PIN that may be missing here: for what is not to wait for it, as a stolen device to leave, or the words of the vault to bring it. */
export async function allowedIfMissing(): Promise<boolean> {
  if (opened.value) return true
  const state = await journal.sharedState()
  return needOf(state) === 'pin' ? ask(state, 'pin') : true
}

/**
 * As `allowedIfMissing`, for what is worth all the PINs, as other words for the vault: once an adult has one, whatever PIN opened the visit, that of such an adult is asked for unless it was
 * given in this visit, or `former` is of one still. Null when it was not given.
 */
export async function passOfAdult(former?: Pass | null): Promise<Pass | null> {
  for (;;) {
    const state = await journal.sharedState()
    const adults = detailsOf(state).filter(({ isChild, pin }) => !isChild && pin)
    if (adults.length === 0) return (await allowedIfMissing()) ? { hashes: new Set(), visit: visits.peek() } : null
    if (former?.visit === visits.peek() && adults.some(({ pin }) => former.hashes.has(pin!.hash))) return former
    if (adults.some(isKnown)) return { hashes: given.peek(), visit: visits.peek() }
    // One that is asked for already may be of others.
    if (!underWay) return askFor(state, 'pin', adults, needOf(state) === 'pin')
    await underWay
  }
}

/** Has a child let through, or tells it why it cannot be. */
export async function givePin(): Promise<boolean> {
  if (opened.value) return true
  const state = await journal.sharedState()
  if (needOf(state) === 'pin') return ask(state, 'pin')
  return ask(state, (await readSummary())?.isMissing ? 'missing' : 'none')
}

/** What a try gives: `millis` is how long the next one waits, 0 when it does not. */
export type Tried = { kind: 'right'; pass: Pass } | { kind: 'wrong' | 'waiting'; millis: number }

/** The one profile whose tries are counted, null when several would do. */
export const aloneOf = (of: ProfileDetail[] | null): string | null => (of?.length === 1 ? of[0]!.id : null)

/** Whether `pin` is that of one of the profiles, whichever unless it is to be one `of` some of them. */
export async function tryPin(pin: string, of: ProfileDetail[] | null): Promise<Tried> {
  const profiles = detailsOf(await journal.sharedState()).filter(({ pin }) => pin)
  const looked = of === null ? profiles : profiles.filter(({ id }) => of.some((one) => one.id === id))
  // From here to the count, nothing else runs.
  const alone = aloneOf(of)
  const left = waitLeft(Date.now(), alone)
  if (left > 0) return { kind: 'waiting', millis: left }
  const millis = countTry(Date.now(), alone)
  const its = visits.peek()
  const isRight = await Promise.all(looked.map((profile) => isRightPin(pin, profile.pin!)))
  const right = looked.filter((_, at) => isRight[at])
  if (right.length === 0) return { kind: 'wrong', millis }
  for (const { id } of right) forgetTries(id)
  // A child who gives its own does not get free tries at that of an adult.
  if (right.some(({ isChild }) => !isChild) || !profiles.some(({ isChild }) => !isChild)) forgetTries()
  else if (alone === null) takeTryBack()
  return { kind: 'right', pass: { hashes: new Set(right.map(({ pin }) => pin!.hash)), visit: its } }
}

/**
 * As the same one of the journal, once the PIN was given if it is to be. Fails with `NotAllowed` when it was not. A child on its profile is asked for none when all that `make` says is its own,
 * nor when there is nothing to be made any more, which its PIN would not change.
 */
export async function writeGesture(make: (state: Overlay) => Change[] | null, vault?: Identifier, file?: journal.NamedFile): ReturnType<typeof journal.writeGesture> {
  if (opened.value) return journal.writeGesture(make, vault, file)
  let waiting: Overlay | null = null
  // Of the state that would be changed: a child may have come since the page was drawn.
  const made = await journal.writeGesture(
    (state) => {
      waiting = null
      if (needOf(state) === 'nothing') return make(state)
      const child = childHere(state)
      if (child !== null) {
        try {
          const changes = make(state)
          if (!changes || changes.every((change) => isItsOwn(change, child))) return changes
        } catch (error) {
          if (!(error instanceof WaitsForPin)) throw error
        }
      }
      waiting = state
      return null
    },
    vault,
    file,
  )
  if (waiting === null) return made
  if (!(await isAllowedAt(waiting))) throw new NotAllowed()
  return journal.writeGesture(make, vault, file)
}

/** Those of the household as it is now. */
export const profilesNow = async (): Promise<ProfileDetail[]> => detailsOf(await journal.sharedState())

/**
 * Gives the profile of `pass` another PIN in place of the one it has, whoever is there: a child too, who knows none of the words. Nothing opens by it, and the new PIN is to be given as any other.
 * Gives whether it was written: `pass` is worth nothing more, whatever comes of it, nor is it in another visit than it was given in. The words may not be those in force where the vault is known in part.
 */
export async function givePinByWords(pass: WordsPass, kept: KeptPin): Promise<boolean> {
  const made = await journal.writeGesture((state, { vault, body }, isInPart) => {
    const its = detailOf(state, pass.profile)
    if (!pass.use(vault, body.recovery) || pass.visit !== visits.peek() || isInPart || !its?.pin) return null
    const gesture = withPin(state, its, kept)
    return typeof gesture === 'string' ? null : gesture.changes
  })
  if (!made) return false
  // Whoever has the words is not kept waiting for the wrong PINs of before.
  for (const of of [pass.profile, null]) forgetTries(of)
  writtenOver.value++
  void sendChanges()
  return true
}

export const writeChanges = async (changes: Change[], vault?: Identifier, file?: journal.NamedFile): Promise<void> => void (await writeGesture(() => changes, vault, file))

export async function checkWriting(vault: Identifier): Promise<void> {
  if (!(await allowed())) throw new NotAllowed()
  await journal.checkWriting(vault)
}
