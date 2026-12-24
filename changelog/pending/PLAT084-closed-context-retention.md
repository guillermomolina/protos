- New tests check that a closed Context and its objects are released while its
  Engine stays open, also when another open Context runs the same code. Language
  behavior does not change.
