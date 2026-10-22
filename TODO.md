# SnatchLock TODO

- [ ] ModelStore.import/store: importing a model whose slug conflicts with an
  existing model must give a hard error ("slug already in use"), instead of
  silently replacing the old model's file. Slugs are unique keys — enforce it
  at the import boundary. (Currently: same-slug import deletes + overwrites.)
