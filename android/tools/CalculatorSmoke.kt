package com.paylens.app

internal fun calculatorSmoke() {
    fun enter(vararg keys: String) = keys.fold(PayCalculator()) { state, key -> state.key(key) }
    check(enter("3","5","+","2","0","+","1","5","=").amount == 7000L)
    check(enter("3","5","+","2","0","+","1","5").amount == 7000L)
    check(enter("2","+","3","×","4").amount == 1400L)
    check(enter("0",".","1","+","0",".","2").amount == 30L)
    check(enter("1","÷","3").amount == 33L)
    check(enter("2","÷","0").error)
    check(enter("2","÷","0").amount == null)
    check(enter("5","+").amount == null)
    check(enter("5","+","−","2").amount == 300L)
    check(enter("2","−","5").amount == null)
    check(enter("2","+","3","=","7").amount == 700L)
    check(enter("2","+","3","=","×","4").amount == 2000L)
    check(enter("2","+","back").amount == 200L)
    check(enter("1",".","2","3","4").amount == 123L)
    check(enter("9","9","9","9","9","9","+","1").amount == null)
    check(enter("1","÷","8").amount == 13L)
    check(enter("2","+","3","clear").amount == null)
}
