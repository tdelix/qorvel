import { test } from 'vitest'
import { checks } from '../../tests/crypto/checks.ts'

// Some go through tens of megabytes: a busy machine is not a failure.
for (const [name, check] of Object.entries(checks)) test(name, check, 30_000)
