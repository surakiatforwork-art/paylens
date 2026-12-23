// Executed on the macOS runner together with the Foundation calculator implementation.
func calculate(_ keys:[String])->Calculator {
    var c=Calculator()
    for key in keys{c.key(key)}
    return c
}
precondition(calculate(["3","5","+","2","0","+","1","5","="]).cents == 7000)
precondition(calculate(["2","+","3","×","4"]).cents == 1400)
precondition(calculate(["0",".","1","+","0",".","2"]).cents == 30)
precondition(calculate(["1","÷","8"]).cents == 13)
precondition(calculate(["2","÷","0"]).cents == nil)
precondition(calculate(["5","+"]).cents == nil)
precondition(calculate(["2","−","5"]).cents == nil)
precondition(calculate(["2","+","3","=","×","4"]).cents == 2000)
print("Calculator smoke tests passed")
