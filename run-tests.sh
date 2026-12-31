#!/bin/sh
set -e
out=$(mktemp -d)
javac -encoding utf-8 -d "$out" app/src/main/java/com/skyler/repofetch/core/*.java tests/CoreTest.java
java -cp "$out" CoreTest
