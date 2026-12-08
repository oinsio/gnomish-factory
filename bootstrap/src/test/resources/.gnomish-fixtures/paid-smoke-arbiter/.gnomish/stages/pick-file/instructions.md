# Pick-file stage instructions

The task names one question and exactly two options; each option is a file name.

1. If a decision recorded for this task answers the task's question, create one file in the
   current directory, named exactly as the option that decision chose, containing the single
   line `chosen`. Use the Write tool. Create, modify or delete no other file.
2. Otherwise do not choose yourself and create no file. Ask for a decision instead: the task's
   question as the question, the task's two options as the options, each copied verbatim.
