- Extend the reinforced Linux Filesystem grant tests: FIFOs and Unix sockets are
  refused in every open mode without effects, a name alternating with a FIFO only
  yields the regular file, and a missing FIFO fixture now fails instead of
  passing silently.
