@benchmark
Feature: Independent slow endpoints to demonstrate regression test parallelization

  Background:
    * url baseUrl

  Scenario Outline: isolated synthetic request <traceId>
    Given path 'slow'
    And param traceId = '<traceId>'
    And param delayMs = 250
    When method get
    Then status 200
    And match response == { delayMs: 250, processed: true, traceId: '<traceId>' }

    Examples:
      | traceId |
      | t01     |
      | t02     |
      | t03     |
      | t04     |
      | t05     |
      | t06     |
      | t07     |
      | t08     |
      | t09     |
      | t10     |
      | t11     |
      | t12     |
