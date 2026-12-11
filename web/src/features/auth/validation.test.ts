import { validateRegistration } from './validation';

const ok = { email: 'a@b.co', username: 'abc', password: 'password1', confirm: 'password1' };

it('flags confirm mismatch', () =>
  expect(validateRegistration({ ...ok, confirm: 'password2' }).confirm).toBeDefined());

it('rejects usernames outside the pattern', () =>
  ['ab', 'al ice', 'Алиса', 'a'.repeat(33)].forEach((u) =>
    expect(validateRegistration({ ...ok, username: u }).username).toBeDefined()));

it('rejects passwords over 72 UTF-8 bytes', () =>
  expect(validateRegistration({ ...ok, password: 'é'.repeat(37), confirm: 'é'.repeat(37) }).password).toBeDefined());

it('rejects short passwords and bad emails', () => {
  expect(validateRegistration({ ...ok, password: 'short', confirm: 'short' }).password).toBeDefined();
  expect(validateRegistration({ ...ok, email: 'nope' }).email).toBeDefined();
});

it('accepts a valid form', () =>
  expect(validateRegistration({ email: 'a@b.co', username: 'a.b-c_9', password: 'password', confirm: 'password' })).toEqual({}));
