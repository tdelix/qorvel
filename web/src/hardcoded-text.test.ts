import { globSync, readFileSync } from 'node:fs'
import { parseSync } from 'vite'
import { expect, test } from 'vitest'

const spoken = new Set(['alt', 'aria-label', 'aria-description', 'aria-roledescription', 'aria-valuetext', 'label', 'placeholder', 'title'])
/** What components are given that nobody reads. */
const unspoken = new Set(['id', 'key', 'name', 'to', 'why'])
const isText = (value: unknown): value is string => typeof value === 'string' && /\p{L}/u.test(value.replaceAll('QorveL', ''))

/** Texts written in the markup of a component, where a translated one belongs. */
function hardcoded(source: string): string[] {
  const { program, errors } = parseSync('view.tsx', source, { lang: 'tsx' })
  if (errors.length > 0) throw new Error(errors[0]?.message)
  const found: string[] = []
  const add = (value: unknown) => {
    if (isText(value)) found.push(value.trim())
  }
  const addExpression = (node: any): void => {
    if (node?.type === 'JSXExpressionContainer') addExpression(node.expression)
    else if (node?.type === 'Literal') add(node.value)
    else if (node?.type === 'TemplateLiteral') node.quasis.forEach((part: any) => add(part.value.cooked))
    else if (node?.type === 'ConditionalExpression') [node.consequent, node.alternate].forEach(addExpression)
    else if (node?.type === 'LogicalExpression') [node.left, node.right].forEach(addExpression)
  }
  const visit = (node: any): void => {
    if (Array.isArray(node)) return node.forEach(visit)
    if (!node || typeof node !== 'object') return
    if (node.type === 'JSXText') add(node.value)
    if (node.type === 'JSXElement' || node.type === 'JSXFragment') node.children.forEach(addExpression)
    if (node.type === 'JSXOpeningElement') {
      const isComponent = /^\p{Lu}/u.test(node.name.name ?? '')
      for (const { name, value } of node.attributes) {
        if (spoken.has(name?.name) || (isComponent && !unspoken.has(name?.name))) addExpression(value)
      }
    }
    Object.values(node).forEach(visit)
  }
  visit(program)
  return found
}

test('the check sees the texts of a component', () => {
  const source = `const a = <p title="One" class="two">Three {'Four'} {b ? \`Five \${c}\` : text('six')} QorveL ✕<Row to="list" about="Seven" /></p>`
  expect(hardcoded(source).sort()).toEqual(['Five', 'Four', 'One', 'Seven', 'Three'])
})

test('no component writes a text of its own', () => {
  const files = globSync('src/**/*.tsx').filter((file) => !file.endsWith('.test.tsx'))
  expect(files.length).toBeGreaterThan(0)
  expect(files.flatMap((file) => hardcoded(readFileSync(file, 'utf8')).map((words) => `${file}: ${words}`))).toEqual([])
})
