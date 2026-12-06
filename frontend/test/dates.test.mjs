import assert from 'node:assert/strict'
import test from 'node:test'
import { addDays, habitRange, overlapsDay, shiftMonth } from '../src/dates.ts'

test('the month grid advances across a leap day and a year boundary', () => {
  assert.equal(addDays('2028-02-28', 1), '2028-02-29')
  assert.equal(shiftMonth('2026-12-04', 1), '2027-01-01')
})

test('an event overlaps both days only when it extends past midnight', () => {
  const day = '2026-12-05'
  assert.equal(overlapsDay('2026-12-04T23:00:00', `${day}T00:00:00`, day), false)
  assert.equal(overlapsDay('2026-12-04T23:00:00', `${day}T00:00:01`, day), true)
  assert.equal(overlapsDay(`${day}T00:00`, `${day}T00:00:00`, day), true)
})

test('a selected week starts Sunday and ends Saturday across month boundaries', () => {
  assert.deepEqual(habitRange('2026-12-05', 'week'), { from: '2026-11-29', to: '2026-12-05' })
  assert.deepEqual(habitRange('2026-12-06', 'week'), { from: '2026-12-06', to: '2026-12-12' })
})

test('a selected month uses its real last day', () => {
  for (const [month, end] of [['2026-02', '28'], ['2028-02', '29'], ['2026-04', '30'], ['2026-12', '31']]) {
    assert.deepEqual(habitRange(`${month}-12`, 'month'), { from: `${month}-01`, to: `${month}-${end}` })
  }
})
