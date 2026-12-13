### Changed

- Generic compact lexical reads now follow the existing live captured-scope and
  receiver selection when the executing frame layout proves current-local absence
  and the invoked Closure has its own Prelude, avoiding unnecessary activation
  publication for successful reads. Later publication restores current-local
  priority; missing proofs and missing bindings retain exact-activation resolution.
  Regression coverage includes live mutation, guest null, receiver binding,
  independent environments, publication and real Bytecode reads of `Encoding`.

- Reading a name outside the executing Closure's physical lexical layout no
  longer installs unrelated frame-local authority prematurely. Existing
  lexical selection, dynamic shadowing and frame retention remain authoritative.
