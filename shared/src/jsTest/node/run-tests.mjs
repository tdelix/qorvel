// Runs the compiled tests, given as its argument, with the test runner Node carries: kotlin.test calls the functions of
// Jasmine it finds. The runner of the Kotlin plugin would download Yarn, Mocha and what they depend on.
import test from 'node:test';
import { pathToFileURL } from 'node:url';

let found = 0;
globalThis.describe = test.describe;
globalThis.it = (name, body) => { found++; return test.it(name, body); };
globalThis.xdescribe = test.describe.skip;
globalThis.xit = test.it.skip;

await import(pathToFileURL(process.argv[2]));

test.it('there are tests to run', () => { if (found === 0) throw new Error('No test found in ' + process.argv[2]); });
