### Changed

- An Error transfer whose handler has already been selected no longer publishes
  the exact activation of compact source-call frames it crosses. Handler
  selection, Error identity and frame headers are preserved; a transfer whose
  selection is withdrawn by a foreign callback boundary resumes ordinary
  selection and activation materialization on later propagation.
