Feature: Synthetic commerce order API regression checks

  Background:
    * url baseUrl
    * def orderSchema = read('classpath:schemas/order.json')
    * def createOrder = read('classpath:helpers/create-order.feature')

  @smoke @regression
  Scenario: create order then retrieve it using the returned identifier
    Given path 'orders'
    And request { sku: 'DEMO-42', quantity: 2, unitPrice: 12.50 }
    When method post
    Then status 201
    And match response == orderSchema
    And match response contains { sku: 'DEMO-42', quantity: 2, unitPrice: 12.5, total: 25 }
    * def createdId = response.id
    Given path 'orders', createdId
    When method get
    Then status 200
    And match response == orderSchema
    And match response.id == createdId
    And match response.total == 25

  @regression
  Scenario: idempotent retry returns the same order instead of creating a duplicate
    Given path 'orders'
    And header Idempotency-Key = 'unique-demo-idempotency-key'
    And request { sku: 'RETRY-1', quantity: 1, unitPrice: 19.99 }
    When method post
    Then status 201
    * def originalId = response.id
    Given path 'orders'
    And header Idempotency-Key = 'unique-demo-idempotency-key'
    And request { sku: 'RETRY-1', quantity: 1, unitPrice: 19.99 }
    When method post
    Then status 200
    And match response.id == originalId
    And match response.total == 19.99

  @negative
  Scenario: idempotency key cannot be reused with a different request
    Given path 'orders'
    And header Idempotency-Key = 'other-demo-key'
    And request { sku: 'SKU-A', quantity: 1, unitPrice: 10.00 }
    When method post
    Then status 201
    Given path 'orders'
    And header Idempotency-Key = 'other-demo-key'
    And request { sku: 'SKU-B', quantity: 1, unitPrice: 10.00 }
    When method post
    Then status 409
    And match response.error == 'IDEMPOTENCY_CONFLICT'

  @negative
  Scenario Outline: invalid order quantity <quantity> is rejected
    Given path 'orders'
    And request { sku: 'INVALID-QTY', quantity: <quantity>, unitPrice: 12.5 }
    When method post
    Then status 400
    And match response.error == 'INVALID_ORDER'
    Examples:
      | quantity |
      | 0        |
      | -1       |
      | 1001     |
      | 2.5      |
      | '3'      |
      | null     |

  @negative
  Scenario: unknown order returns 404
    Given path 'orders', 'ord-does-not-exist'
    When method get
    Then status 404
    And match response.error == 'ORDER_NOT_FOUND'

  @regression
  Scenario Outline: quantity boundary <quantity> is accepted
    Given path 'orders'
    And request { sku: 'BOUNDARY-QTY', quantity: <quantity>, unitPrice: 1.25 }
    When method post
    Then status 201
    And match response == orderSchema
    And match response.quantity == <quantity>
    And match response.total == <total>
    Examples:
      | quantity | total |
      | 1        | 1.25  |
      | 1000     | 1250  |

  @regression
  Scenario: every new order receives a unique identifier
    * def first = call createOrder { order: { sku: 'UNIQ', quantity: 1, unitPrice: 1 } }
    * def second = call createOrder { order: { sku: 'UNIQ', quantity: 1, unitPrice: 1 } }
    * match first.created.id != second.created.id
    Given path 'orders', second.created.id
    When method get
    Then status 200
    And match response == second.created

  @regression
  Scenario: requests without an idempotency key are never deduplicated
    * def first = call createOrder { order: { sku: 'NO-KEY', quantity: 1, unitPrice: 5 } }
    * def second = call createOrder { order: { sku: 'NO-KEY', quantity: 1, unitPrice: 5 } }
    * match first.responseStatus == 201
    * match second.responseStatus == 201
    * match first.created.id != second.created.id

  @regression
  Scenario Outline: total is calculated with exact decimal arithmetic: ${case}
    * def result = call createOrder { order: { sku: 'PRICING', quantity: '#(quantity)', unitPrice: '#(unitPrice)' } }
    * match result.created.total == total
    Examples:
      | read('classpath:data/pricing-cases.json') |

  @regression
  Scenario: zero unit price is accepted as a free item
    Given path 'orders'
    And request { sku: 'FREE-SAMPLE', quantity: 3, unitPrice: 0 }
    When method post
    Then status 201
    And match response.total == 0

  @negative
  Scenario Outline: invalid order payload is rejected: <case>
    Given path 'orders'
    And request <body>
    When method post
    Then status 400
    And match response.error == 'INVALID_ORDER'
    Examples:
      | case                     | body                                          |
      | missing sku              | { quantity: 1, unitPrice: 1 }                 |
      | blank sku                | { sku: '  ', quantity: 1, unitPrice: 1 }      |
      | missing quantity         | { sku: 'X', unitPrice: 1 }                    |
      | missing unitPrice        | { sku: 'X', quantity: 1 }                     |
      | string unitPrice         | { sku: 'X', quantity: 1, unitPrice: '1.00' }  |
      | negative unitPrice       | { sku: 'X', quantity: 1, unitPrice: -0.01 }   |
      | more than two decimals   | { sku: 'X', quantity: 1, unitPrice: 1.999 }   |
      | JSON array body          | [ { sku: 'X', quantity: 1, unitPrice: 1 } ]   |

  @negative
  Scenario: malformed JSON body is rejected
    Given path 'orders'
    And header Content-Type = 'application/json'
    And request '{"sku": "X", "quantity": '
    When method post
    Then status 400
    And match response.error == 'INVALID_JSON'

  @negative
  Scenario Outline: unsupported method <verb> on <resource> returns 405
    Given path <resource>
    When method <verb>
    Then status 405
    And match response.error == 'METHOD_NOT_ALLOWED'
    Examples:
      | verb   | resource          |
      | delete | 'orders', 'ord-1' |
      | put    | 'orders'          |
      | get    | 'orders'          |
      | post   | 'health'          |

  @negative
  Scenario Outline: invalid synthetic delay <delayMs> is rejected
    Given path 'slow'
    And param delayMs = '<delayMs>'
    When method get
    Then status 400
    And match response.error == 'INVALID_DELAY'
    Examples:
      | delayMs |
      | -1      |
      | 2001    |
      | abc     |
