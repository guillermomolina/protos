- GITHUB038: The integration queue now updates a Pull Request branch that
  contains merge commits by merging `main` into it instead of rebasing it. It
  does the same when GitHub cannot rebase a branch. Conflicts resolved in a
  merge no longer have to be resolved again by hand each time another Pull
  Request is integrated, and changes made in a merge commit are kept. A Pull
  Request that GitHub can update neither way is reported and skipped, so it
  does not block the others.
