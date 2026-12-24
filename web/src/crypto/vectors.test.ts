import { test } from 'vitest'
import { checks } from '../../tests/crypto/checks.ts'

for (const [name, check] of Object.entries(checks)) test(name, check)
