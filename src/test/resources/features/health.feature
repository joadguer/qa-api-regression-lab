Feature: Synthetic API availability and routing

  Background:
    * url baseUrl

  @smoke
  Scenario: health endpoint returns a stable status contract
    Given path 'health'
    When method get
    Then status 200
    And match response == { status: 'UP' }
    And match header Content-Type contains 'application/json'

  # Regression test for a routing defect found while building this lab: the JDK HttpServer
  # matches contexts by prefix, so '/healthz' used to answer 200 UP and '/orders/ord-1/items'
  # was treated as an order lookup.
  @negative @regression
  Scenario Outline: unknown route <route> returns a JSON 404 instead of leaking into a known handler
    Given path <route>
    When method get
    Then status 404
    And match response == { error: 'NOT_FOUND' }
    And match header Content-Type contains 'application/json'
    Examples:
      | route                        |
      | 'healthz'                    |
      | 'health', 'details'          |
      | 'slowly'                     |
      | 'orders', 'ord-1', 'items'   |
      | 'does-not-exist'             |
