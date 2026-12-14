// UC-EVA-submit-evaluation with BR-deactivated-student: what the peer evaluation form does when only some of its
// evaluations save, say because a teammate was deactivated after the form loaded. The team, the saved evaluations,
// and the save calls are stubbed; the backend's own tests cover the server's refusal itself.
// Run against the dev stack (backend + `npm run dev`) with `npm run cy:open`.

const alice = { id: 901, firstName: 'Alice', lastName: 'Active', enabled: true }
const bob = { id: 902, firstName: 'Bob', lastName: 'Gone', enabled: true }

const ok = (data, message = 'OK') => ({ flag: true, code: 200, message, data })

// Stubs the team (`teamBefore` until the first save, `teamAfter` from then on), the evaluator's saved evaluations
// (starting from `initiallySaved`), and the save calls. A new evaluation of Bob is refused the first
// `refuseBobTimes` times it is sent, and an update of any evaluation whose id is in `refuseUpdatesOf` is refused.
function stubTeamAndSaved({
  teamBefore = [alice, bob],
  teamAfter = teamBefore,
  initiallySaved = [],
  refuseUpdatesOf = [],
  refuseBobTimes = Infinity
}) {
  let saved = [...initiallySaved]
  let saveAttempted = false
  let bobRefusals = 0
  let criteria = []

  // The rubric comes from the dev stack; its criteria fill the ratings of the stubbed saved evaluations
  cy.intercept('GET', '**/rubrics/*', (req) => {
    req.continue((res) => {
      criteria = res.body.data.criteria
    })
  })
  const withRatings = (evaluation) =>
    evaluation.ratings.length > 0
      ? evaluation
      : {
          ...evaluation,
          ratings: criteria.map((c) => ({
            criterionId: c.criterionId,
            criterion: c.criterion,
            actualScore: 10
          }))
        }

  cy.intercept('GET', '**/students/teams/*', (req) => {
    req.reply({ body: ok(saveAttempted ? teamAfter : teamBefore) })
  }).as('team')
  cy.intercept('GET', '**/evaluations/evaluators/*/week/*', (req) => {
    req.reply({ body: ok(saved.map(withRatings)) })
  }).as('saved')

  // A new evaluation of Bob is refused (up to `refuseBobTimes`); any other is saved with an id
  cy.intercept('POST', '**/evaluations', (req) => {
    saveAttempted = true
    if (req.body.evaluateeId === bob.id && bobRefusals < refuseBobTimes) {
      bobRefusals += 1
      req.reply({
        statusCode: 400,
        body: {
          flag: false,
          code: 400,
          message: 'Bob Gone is deactivated, so no new peer evaluation of her can be submitted.',
          data: null
        }
      })
      return
    }
    const evaluation = { ...req.body, evaluationId: 100 + req.body.evaluateeId }
    saved = [...saved, evaluation]
    req.reply({ body: ok(evaluation, 'Add peer evaluation successfully') })
  }).as('submit')

  cy.intercept('PUT', '**/evaluations/*', (req) => {
    saveAttempted = true
    if (refuseUpdatesOf.includes(req.body.evaluationId)) {
      req.reply({
        statusCode: 400,
        body: {
          flag: false,
          code: 400,
          message: 'This peer evaluation could not be updated.',
          data: null
        }
      })
      return
    }
    req.reply({ body: ok(req.body, 'Update peer evaluation successfully') })
  }).as('update')

  cy.intercept('POST', '**/evaluations/weeks/*/receipt', { body: ok(null) }).as('receipt')
}

function rowFor(name) {
  return cy.contains('.el-table__body tr', name)
}

describe('Submit peer evaluations when some of them cannot be saved', () => {
  beforeEach(() => {
    cy.login('j.smith@abc.edu', '123456')
  })

  it('a teammate deactivated after the form loaded: the others are saved, the spinner stops, and a retry updates rather than resubmits', () => {
    stubTeamAndSaved({ teamAfter: [alice, { ...bob, enabled: false }] })
    cy.visit('/evaluations/submit-evaluations')
    cy.wait(['@team', '@saved'])
    rowFor('Alice Active').find('textarea').first().type('Great work')

    cy.get('[data-cy=evaluations-submit]').click()

    cy.get('@submit.all').should('have.length', 2)
    cy.contains('1 of 2 peer evaluations could not be saved').should('be.visible')
    // Bob is no longer owed, so with Alice saved the submission is complete and its confirmation email goes now
    cy.wait('@receipt')
    cy.contains('A confirmation email has been sent to you.').should('be.visible')

    // Rebuilt from the server: Alice's saved evaluation stays, Bob's row is gone, and the form is in update mode
    rowFor('Alice Active').find('textarea').first().should('have.value', 'Great work')
    cy.contains('.el-table__body', 'Bob Gone').should('not.exist')
    cy.get('[data-cy=evaluations-not-submitted]').should('not.exist')
    cy.get('[data-cy=evaluations-submit]').should('not.exist')
    cy.get('[data-cy=evaluations-update]').should('not.have.class', 'is-loading').click()

    cy.wait('@update')
      .its('request.url')
      .should('match', /\/evaluations\/1001$/)
    cy.get('@submit.all').should('have.length', 2) // Alice was not submitted a second time
    cy.contains('Peer evaluations updated successfully').should('be.visible')
    cy.get('@receipt.all').should('have.length', 1) // An update sends no second confirmation email
  })

  it('a save refused while the teammate is still active: her row keeps what was typed, and a retry submits only her', () => {
    stubTeamAndSaved({ teamAfter: [alice, bob], refuseBobTimes: 1 })
    cy.visit('/evaluations/submit-evaluations')
    cy.wait(['@team', '@saved'])
    rowFor('Bob Gone').find('textarea').first().type('Missed two meetings')

    cy.get('[data-cy=evaluations-submit]').click()

    cy.contains('1 of 2 peer evaluations could not be saved').should('be.visible')
    cy.get('@receipt.all').should('have.length', 0) // Bob is still owed, so the submission is not complete
    rowFor('Bob Gone').find('textarea').first().should('have.value', 'Missed two meetings')
    cy.get('[data-cy=evaluations-not-submitted]').should('exist')
    cy.get('[data-cy=evaluations-submit]').should('not.have.class', 'is-loading').click()

    // Only Bob's unsaved row is sent again; Alice's saved one is updated, never resubmitted
    cy.get('@submit.all').should('have.length', 3)
    cy.get('@submit.all').then((calls) => {
      expect(calls[2].request.body.evaluateeId).to.eq(bob.id)
    })
    cy.wait('@update')
      .its('request.url')
      .should('match', /\/evaluations\/1001$/)
    // With Bob saved on the retry, nothing is owed: the submission is complete and its confirmation email goes
    cy.contains('Peer evaluations submitted successfully').should('be.visible')
    cy.get('@receipt.all').should('have.length', 1)
  })

  it('an update that fails keeps what was typed in that row, not the copy last saved', () => {
    const savedOf = (student, comment) => ({
      evaluationId: 100 + student.id,
      week: '2026-W49',
      evaluatorId: 1,
      evaluateeId: student.id,
      evaluateeName: `${student.firstName} ${student.lastName}`,
      ratings: [],
      publicComment: comment,
      privateComment: ''
    })
    stubTeamAndSaved({
      initiallySaved: [savedOf(alice, 'Old Alice'), savedOf(bob, 'Old Bob')],
      refuseUpdatesOf: [100 + bob.id]
    })
    cy.visit('/evaluations/submit-evaluations')
    cy.wait(['@team', '@saved'])
    rowFor('Bob Gone').find('textarea').first().clear().type('New Bob')

    cy.get('[data-cy=evaluations-update]').click()

    cy.contains('1 of 2 peer evaluations could not be saved').should('be.visible')
    rowFor('Bob Gone').find('textarea').first().should('have.value', 'New Bob')
    cy.get('@receipt.all').should('have.length', 0) // An update sends no confirmation email
  })

  it('with no teammate to evaluate, the form offers no submit and sends nothing', () => {
    stubTeamAndSaved({ teamBefore: [] })
    cy.visit('/evaluations/submit-evaluations')
    cy.wait(['@team', '@saved'])

    cy.get('[data-cy=evaluations-submit]').should('not.exist')
    cy.get('[data-cy=evaluations-update]').should('not.exist')
    cy.get('[data-cy=evaluations-not-submitted]').should('not.exist')
    cy.get('@submit.all').should('have.length', 0)
    cy.get('@receipt.all').should('have.length', 0)
  })
})
