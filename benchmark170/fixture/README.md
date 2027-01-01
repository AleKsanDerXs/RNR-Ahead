# Closed-server regression fixture

Used only on a disposable Haku copy. These two files never go into the release JARs. The fixture adds persistent test records. Keep it out of any real world.

Replace EXAMPLE in History.java.in with the single-line base64 of examples/zero_signal.json from the pinned Expeditions 0.15.0 JAR. Compile History.java for the server lab classpath and Injector.java with ASM core and tree. Pass the extracted lab bench105/Probe.class to Injector. Repack that class and bench105/History.class in the lab probe only.

The first run starts with an empty registry. Every attempt to pin during a lobby, an open run or an active session must fail. Closing a run must restore admission. A second run over the saved world must see six FINISHED, three ABORTED and seven inactive sessions. Both runs must pass the history check before the workload. The separate Skein rollback uses the saved world without the injector.
