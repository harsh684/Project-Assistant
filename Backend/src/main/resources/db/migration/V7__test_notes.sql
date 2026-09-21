-- Phase 4: the generator's own commentary on what it produced.
--
-- V6 was written before this phase had been built, and it modelled the outputs
-- that were obvious at the time: the code, the cases, and the execution result.
-- Building the generator turned up a fourth thing worth keeping.
--
-- The most useful answer a generator can give for some files is "there is
-- nothing here worth testing" - a constants holder, a DTO with no logic, pure
-- configuration. Writing a test that asserts a getter returns what was just set
-- makes a suite look thorough and makes it worthless, so the prompt asks for
-- that refusal explicitly. It needs somewhere to land.
--
-- Not folded into `output`, which is reserved for what the test runner printed.
-- Conflating "why I wrote nothing" with "what happened when this ran" would
-- make both unreadable the moment execution lands.

ALTER TABLE generated_tests ADD COLUMN notes TEXT;
