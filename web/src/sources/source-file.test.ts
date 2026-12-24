import { expect, test } from 'vitest'
import { firstKeyring, member, start, words } from '../../tests/crypto/household.ts'
import { openAttachment } from '../crypto/attachment.ts'
import { readBase64url } from '../crypto/bytes.ts'
import { unwrapFileKey } from '../crypto/wrapped-key.ts'
import { nameOfFile, RefusedFile, sealFile } from './source-file.ts'

const mebibyte = 1024 * 1024
const line = '#EXTINF:-1,Fictive 1\nhttp://fournisseur.example/live/compte-fictif/secret-fictif/1.ts\n'
const list = (name: string, ...parts: string[]) => new File(parts, name)
const keyring = await start(await firstKeyring([member('1')], words('1')), words('1'))
const seal = (file: File) => sealFile(file, keyring)
const refusalOf = (file: File) => seal(file).then(() => null, (error: unknown) => (error instanceof RefusedFile ? error.why : error))

test('a file is sealed as it is, and its key opens it for whoever has the one of the vault', async () => {
  const { identifier, sealed, attachment } = await seal(list('Maison.m3u', '#EXTM3U\r\n', line))
  const place = { vault: keyring.vault, identifier }
  const fileKey = unwrapFileKey(readBase64url(attachment.attachment_key)!, keyring.vaultKey, place, keyring.epoch)
  const size = '#EXTM3U\r\n'.length + line.length
  expect(attachment).toMatchObject({ attachment_id: identifier, attachment_size: size, attachment_raw_size: size })
  // Not compressed: what it weighs would tell of the account inside.
  const content = await openAttachment(sealed, place, fileKey, { sha256: readBase64url(attachment.attachment_sha256)!, size, rawSize: null })
  expect(new TextDecoder().decode(content)).toBe(`#EXTM3U\r\n${line}`)
  expect(new TextDecoder('latin1').decode(sealed)).not.toContain('fictif')
})

test('its source has the name typed, or the one of the file without its end', () => {
  expect(nameOfFile('', list('Ma liste.v2.m3u8'))).toBe('Ma liste.v2')
  expect(nameOfFile('  Chalet ', list('Ma liste.m3u'))).toBe('Chalet')
  expect(nameOfFile('', list('.m3u'))).toBe('M3U')
  expect(nameOfFile('', list(`${'x'.repeat(200)}.m3u`))).toHaveLength(100)
})

test('50 MiB at most once padded, told before the file is read', async () => {
  const sized = (size: number) =>
    new Proxy(list('a.m3u', line), {
      get: (file, key) => (key === 'size' ? size : key === 'arrayBuffer' ? () => Promise.reject(new Error('it was read')) : Reflect.get(file, key)),
    })
  expect(await refusalOf(sized(50 * mebibyte))).toBe('large')
  expect(await refusalOf(sized(50 * mebibyte - 1))).toEqual(new Error('it was read'))
})

test('what holds no address is no list, and one without a header is', async () => {
  for (const other of ['', '#EXTM3U\n#EXTINF:-1,http://fournisseur.example\n', 'PK\u0003\u0004', 'un texte\n']) expect(await refusalOf(list('a.m3u', other)), other).toBe('wrong')
  expect(await refusalOf(list('a.m3u', '\uFEFF  rtmp://fournisseur.example/a'))).toBeNull()
  // Whatever the place of the first one.
  expect(await refusalOf(list('a.m3u', '#\n'.repeat(mebibyte), line))).toBeNull()
})
