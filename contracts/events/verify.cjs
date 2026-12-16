const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const yaml = require('yaml')
const Ajv = require('ajv/dist/2020')
const formats = require('ajv-formats')

const read = name => yaml.parse(fs.readFileSync(path.join(__dirname, name), 'utf8'))
const engine = new Ajv({ strict: false })
formats(engine)
const api = read('../stayready/openapi.yaml')
engine.addSchema({ components: api.components }, 'https://example.org/stayready/openapi.yaml')
const samples = read('accepted.yaml')
const cases = new Map()
const source = {
  RoomConditionChanged: 'roomId',
  AccessGrantPrepared: 'grantId',
  AccessGrantRevoked: 'grantId',
  GuestNoticeDispatched: 'noticeId'
}
function checkIdentity(event) {
  const key = event.producer === 'room-change' ? 'changeId' : source[event.eventType] ?? 'reservationId'
  assert.equal(event.sourceId, event.data[key] ?? event[key])
  if (Object.hasOwn(event.data, 'propertyId')) assert.equal(event.data.propertyId, event.propertyId)
}

for (const scope of ['domain', 'integration']) {
  const schema = read(scope + '.schema.yaml')
  schema.$id = 'https://example.org/events/' + scope + '.schema.yaml'
  const validate = engine.compile(schema)
  for (const event of samples[scope]) {
    assert(validate(event), event.eventType + ' ' + engine.errorsText(validate.errors))
    if (!cases.has(event.eventType)) cases.set(event.eventType, { event, validate })
    checkIdentity(event)
  }
  for (const kind of Object.keys(schema.$defs)) assert(cases.has(kind), kind)
}

const rejected = read('rejected.yaml')
for (const { event: kind, patch, data } of rejected) {
  const { event, validate } = cases.get(kind)
  assert.equal(validate({ ...event, ...patch, data: { ...event.data, ...data } }), false, JSON.stringify({kind,patch,data}))
}

const inbox = new Map()
const receipts = new Set()
function receive(event, subscribers) {
  const key = JSON.stringify([event.producer, event.eventId])
  if (inbox.has(key)) assert.deepEqual(inbox.get(key), event)
  inbox.set(key, event)
  const handled = []
  for (const subscriber of subscribers) {
    const receipt = JSON.stringify([subscriber, key])
    if (receipts.has(receipt)) continue
    receipts.add(receipt)
    handled.push(subscriber)
  }
  return handled
}

const fault = cases.get('RoomConditionChanged').event
const booking = cases.get('ReservationChanged').event
assert.throws(() => checkIdentity({ ...fault, sourceId: '1205' }), assert.AssertionError)
assert.throws(() => checkIdentity({ ...fault, data: { ...fault.data, propertyId: 'p2' } }), assert.AssertionError)
assert.equal(fault.eventId, booking.eventId)
const both = ['readiness', 'room-change']
assert.deepEqual(receive(fault, ['readiness']), ['readiness'])
assert.deepEqual(receive(Object.fromEntries(Object.entries(fault).reverse()), both), ['room-change'])
assert.deepEqual(receive(fault, both), [])
assert.throws(() => receive({ ...fault, sourceVersion: 99 }, both), assert.AssertionError)
assert.deepEqual(receive(booking, both), both)
assert.equal(inbox.size, 2)
assert.equal(receipts.size, 4)
console.log('정상', samples.domain.length + samples.integration.length, '거부', rejected.length, '구독자별 재생 통과')
