import { after, before, beforeEach, test } from 'node:test'
import { readFileSync } from 'node:fs'
import { assertFails, assertSucceeds, initializeTestEnvironment } from '@firebase/rules-unit-testing'
import { setLogLevel } from 'firebase/app'
import { collection, deleteDoc, doc, getDoc, getDocs, setDoc, updateDoc } from 'firebase/firestore'

// Refusals are what these tests want, so they aren't worth a line each.
setLogLevel('silent')
let env
const good = { version: 1, name: 'Sam', notes: 'likes tea\nאוהב קפה', look: { pointer: 'HALO' } }
const google = { firebase: { sign_in_provider: 'google.com' }, email_verified: true }
const password = verified => ({ firebase: { sign_in_provider: 'password' }, email_verified: verified })
const as = (uid, token = google) => env.authenticatedContext(uid, token).firestore()
const mine = (db, uid = 'sam') => doc(db, 'users', uid)

before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-halo',
    firestore: { rules: readFileSync(new URL('../../firestore.rules', import.meta.url), 'utf8') },
  })
})
beforeEach(() => env.clearFirestore())
after(() => env.cleanup())
const exists = (path, data = good) => env.withSecurityRulesDisabled(c => setDoc(doc(c.firestore(), path), data))

test('people read and change their own document', async () => {
  const db = as('sam')
  await assertSucceeds(getDoc(mine(db)))
  await assertSucceeds(setDoc(mine(db), good))
  await assertSucceeds(updateDoc(mine(db), { name: '', notes: '' }))
  await assertSucceeds(getDoc(mine(db)))
})

test('a deleted user leaves a mark that nobody can replace or remove', async () => {
  for (const first of [true, false]) {
    await env.clearFirestore()
    const db = as('sam')
    if (first) await assertSucceeds(setDoc(mine(db), good))
    // Without a mark, a phone with a login that still counts could upload everything again.
    await assertFails(deleteDoc(mine(db)))
    for (const bad of [{ deleted: false }, { deleted: true, name: 'Sam' }]) await assertFails(setDoc(mine(db), bad))
    await assertFails(setDoc(mine(as('robin')), { deleted: true }))
    await assertSucceeds(setDoc(mine(db), { deleted: true }))
    await assertSucceeds(setDoc(mine(db), { deleted: true }))
    await assertFails(setDoc(mine(db), good))
    await assertFails(updateDoc(mine(db), { name: 'Sam' }))
    await assertFails(deleteDoc(mine(db)))
    await assertSucceeds(getDoc(mine(db)))
  }
})

test('without a confirmed address, only a mark is possible, and only where nothing is', async () => {
  const mark = { deleted: true }
  const db = as('sam', password(false))
  await assertFails(setDoc(mine(env.unauthenticatedContext().firestore()), mark))
  await assertFails(setDoc(mine(as('robin', password(false))), mark))
  for (const bad of [good, { ...mark, name: 'Sam' }, { deleted: false }, {}]) await assertFails(setDoc(mine(db), bad))
  await exists('users/sam')
  // Someone confirmed the address meanwhile, so this is a real user's.
  await assertFails(setDoc(mine(db), mark))
  await assertFails(updateDoc(mine(db), mark))
  await env.clearFirestore()
  await assertSucceeds(setDoc(mine(db), mark))
  await assertSucceeds(setDoc(mine(db), mark))
  await assertFails(getDoc(mine(db)))
  await assertFails(deleteDoc(mine(db)))
  // The address is confirmed later, or on another phone.
  await assertFails(setDoc(mine(as('sam', password(true))), good))
})

test('nobody reaches the document of someone else', async () => {
  await exists('users/sam')
  for (const db of [as('robin'), env.unauthenticatedContext().firestore()]) {
    await assertFails(getDoc(mine(db)))
    await assertFails(setDoc(mine(db), good))
    await assertFails(updateDoc(mine(db), { name: 'x' }))
    await assertFails(deleteDoc(mine(db)))
  }
})

test('nobody can list the users, not even one with a document', async () => {
  await exists('users/sam')
  await assertFails(getDocs(collection(as('sam'), 'users')))
})

test('a password login works only with a confirmed email', async () => {
  await exists('users/sam')
  for (const token of [password(false), { firebase: { sign_in_provider: 'password' } }]) {
    const db = as('sam', token)
    await assertFails(getDoc(mine(db)))
    await assertFails(setDoc(mine(db), good))
    await assertFails(deleteDoc(mine(db)))
  }
  await assertSucceeds(getDoc(mine(as('sam', password(true)))))
})

test('only the listed fields are accepted, with their types and sizes', async () => {
  const db = as('sam')
  const { notes, ...missing } = good
  const bad = [
    { ...good, token: 'secret' }, { ...good, look: { ...good.look, key: 'secret' } }, missing,
    { ...good, version: 2 }, { ...good, name: 'x'.repeat(41) }, { ...good, name: 5 },
    { ...good, notes: 'x'.repeat(6001) }, { ...good, notes: ['x'] },
    { ...good, look: 'HALO' }, ...['pointer', 'glow', 'speed', 'close_button'].flatMap(key =>
      [{ ...good, look: { [key]: 'x'.repeat(21) } }, { ...good, look: { [key]: { a: 1 } } }]),
  ]
  for (const data of bad) await assertFails(setDoc(mine(db), data))
  await assertSucceeds(setDoc(mine(db), good))
  for (const data of bad.filter(d => d !== missing)) await assertFails(setDoc(mine(db), data))
  // Halo counts characters, and a Hebrew letter must not count twice.
  for (const letter of ['x', 'א']) {
    await assertSucceeds(setDoc(mine(db), { ...good, name: letter.repeat(40), notes: letter.repeat(3000), look: {} }))
    await assertSucceeds(setDoc(mine(db), { ...good, notes: Array(3000).fill(letter).join('\n') }))
    await assertFails(setDoc(mine(db), { ...good, notes: letter.repeat(3001) }))
    await assertFails(setDoc(mine(db), { ...good, notes: Array(3001).fill(letter).join('\n') }))
  }
})

test('no app reaches anything else, such as its own connections or what lies below its document', async () => {
  for (const path of ['connections/sam', 'shared/calls', 'users/sam/more/one']) {
    await exists(path, { a: 1 })
    const place = doc(as('sam'), path)
    await assertFails(getDoc(place))
    await assertFails(setDoc(place, good))
    await assertFails(deleteDoc(place))
  }
})
