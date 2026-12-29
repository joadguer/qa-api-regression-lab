@ignore
Feature: Reusable step - create an order and return it

  # Usage from another feature:
  #   * def result = call read('classpath:helpers/create-order.feature') { order: { sku: 'A', quantity: 1, unitPrice: 1 } }
  #   * def created = result.created
  # Optional argument: idempotencyKey
  Scenario: create order
    * url baseUrl
    * def key = karate.get('idempotencyKey')
    * headers (key ? { 'Idempotency-Key': key } : {})
    * path 'orders'
    * request order
    * method post
    * match [200, 201] contains responseStatus
    * match response == read('classpath:schemas/order.json')
    * def created = response
