- BUG058: Creating a slot no longer leaves a virtual call in compiled code. Roots
  that create slots compile again under the strict compilation audit, which
  treats such calls as errors.
- BUG058: The buffered and text I/O drivers no longer leave a virtual call in
  compiled code when they check, resume or keep a pending wait.
