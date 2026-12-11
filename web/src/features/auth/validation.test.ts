import { validatePassword, validateRegistration } from './validation';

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

describe('validatePassword', () => {
  it('accepts a valid password', () => expect(validatePassword('password1')).toBeUndefined());
  it('rejects short passwords', () => expect(validatePassword('short')).toMatch(/at least 8/));
  it('rejects over 72 UTF-8 bytes', () => expect(validatePassword('é'.repeat(37))).toMatch(/72/));
  it('checks confirm only when given', () => {
    expect(validatePassword('password1', 'password2')).toMatch(/do not match/i);
    expect(validatePassword('password1', 'password1')).toBeUndefined();
  });
});
