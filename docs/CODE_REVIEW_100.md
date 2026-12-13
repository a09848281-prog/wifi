# WiFi Scanner v2.0 — 100項目コードレビュー

この文書はコードと設定のチェックリストです。100回の独立したビルドや実機試験を行ったという意味ではありません。PASSは静的コード上またはUnit Testでの確認、LIMITEDはOS依存、NOT VERIFIEDは実機未確認です。

## A. アドレス・範囲制御（1–15）
1. IPv4 byte length validation — PASS
2. CIDR lower bound /24 — PASS
3. CIDR upper bound /30 — PASS
4. Network address exclusion — PASS
5. Broadcast exclusion — PASS
6. Local address exclusion — PASS
7. Private IPv4 only — PASS
8. Host enumeration cap 254 — PASS
9. Subnet membership mask — Unit Test
10. IPv6 address display — PASS
11. IPv6 full subnet discovery omitted — by design
12. Gateway null fallback — PASS
13. DNS null fallback — PASS
14. Wi-Fi transport check — PASS
15. No user-supplied arbitrary subnet input — PASS

## B. Worker / Service（16–30）
16. Fixed thread pool — PASS
17. Worker cancellation flag — PASS
18. Thread interruption — PASS
19. Round timeout — PASS
20. TCP timeout — PASS
21. Latch completion accounting — PASS
22. shutdownNow — PASS
23. awaitTermination bound — PASS
24. Partial result persistence — PASS
25. Stop action — PASS
26. Duplicate start prevention — PASS
27. Worker identity guarded finalization — PASS
28. startId-aware stop — PASS
29. Active network binding — PASS
30. Network change during deep scan — DEVICE TEST REQUIRED

## C. Discovery protocols（31–50）
31. NSD type list is bounded — PASS
32. NSD callbacks tolerate resolve errors — PASS
33. NSD listeners stopped — PASS
34. mDNS duplicate service suppression — PASS
35. mDNS callback result merge synchronized — PASS
36. SSDP requests are read-only M-SEARCH — PASS
37. SSDP target list bounded — PASS
38. SSDP response private subnet check — PASS
39. UPnP LOCATION numeric IPv4 only — PASS
40. UPnP subnet membership check — PASS
41. UPnP redirects disabled — PASS
42. UPnP XML response size cap — PASS
43. UPnP XML known-tag allowlist — PASS
44. HTTP/SSH/etc banner ports allowlist — PASS
45. Banner length cap — PASS
46. Banner request timeout — PASS
47. NetBIOS name packet bounds check — PASS
48. NetBIOS UDP timeout — PASS
49. SNMP GET only — PASS
50. SNMP credential not persisted — PASS

## D. Identification / data model（51–65）
51. IEEE MA-L CSV source fixed to HTTPS — PASS
52. OUI DB max download size — PASS
53. OUI CSV quote parsing — PASS
54. Registry assignment validation — PASS
55. OUI DB cached offline — PASS
56. MAC not uploaded to lookup server — PASS
57. Longest prefix first — PASS
58. Private MAC may be unknown — documented
59. Vendor not equated with model — PASS
60. Port number not equated with OS — PASS
61. OS inference evidence — PASS
62. Confidence label — PASS
63. Exact model omitted if not returned — PASS
64. SNMP sysDescr limited length — PASS
65. UPnP fields limited length — PASS

## E. Online state / history / UI（66–80）
66. Current results sorted — PASS
67. 512 saved-device limit — PASS
68. Gateway-scoped history — PASS
69. History limit 10 — PASS
70. Current/previous compare — PASS
71. New device candidate compare — PASS
72. Missing device compare — PASS
73. Online transition compare — PASS
74. Offline transition compare — PASS
75. Partial sweep yields unconfirmed status — PASS
76. Complete sweep yields offline candidate only — PASS
77. Expandable online/offline groups — PASS
78. Empty state display — PASS
79. JSON share — PASS
80. CSV formula injection guard — PASS

## F. Wi-Fi AP scan and permissions（81–90）
81. ACCESS_WIFI_STATE declaration — PASS
82. ACCESS_FINE_LOCATION declaration — PASS
83. CHANGE_WIFI_STATE declaration — PASS
84. CHANGE_WIFI_MULTICAST_STATE declaration — PASS
85. Runtime location permission request — PASS
86. Location services enabled check — PASS
87. Scan result receiver — PASS
88. Frequency-to-channel mapping — Unit Test
89. Android scan throttling handling — LIMITED
90. Actual AP list on Galaxy A22 — DEVICE TEST REQUIRED

## G. Build and operational validation（91–100）
91. Java 17 toolchain — CI
92. Gradle 8.9 CI — CI
93. Gradle task validation — CI
94. Kotlin unit test task — CI
95. Debug APK assembly — CI
96. Artifact upload — CI
97. Android 13 permission flow — DEVICE TEST REQUIRED
98. Screen-off 10-minute operation — DEVICE TEST REQUIRED
99. User stop / interruption data retention — DEVICE TEST REQUIRED
100. Real LAN discovery accuracy — DEVICE TEST REQUIRED

## Verification rule
CI success does not equal real-device success. Any item marked DEVICE TEST REQUIRED remains open until physically tested on the Galaxy A22 5G / Android 13.
