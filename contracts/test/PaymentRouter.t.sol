// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {Test} from "forge-std/Test.sol";

import {MockUSDC} from "../src/MockUSDC.sol";
import {PaymentRouter} from "../src/PaymentRouter.sol";

contract PaymentRouterTest is Test {
    MockUSDC private token;
    PaymentRouter private router;
    address private payer = makeAddr("payer");
    address private recipient = makeAddr("recipient");
    bytes32 private constant REFERENCE = keccak256("payment-intent-00000000-0000-0000-0000-000000000001");

    function setUp() external {
        token = new MockUSDC();
        router = new PaymentRouter();
        token.mint(payer, 1_000_000_000);
    }

    function testPayTransfersApprovedFundsAndEmitsCanonicalEvent() external {
        uint256 amount = 123_456_789;

        vm.prank(payer);
        token.approve(address(router), amount);

        vm.expectEmit(true, true, true, true, address(router));
        emit PaymentRouter.PaymentExecuted(payer, address(token), recipient, amount, REFERENCE);

        vm.prank(payer);
        router.pay(IERC20(address(token)), recipient, amount, REFERENCE);

        assertEq(token.balanceOf(payer), 876_543_211);
        assertEq(token.balanceOf(recipient), amount);
        assertEq(token.allowance(payer, address(router)), 0);
    }

    function testPayRevertsWhenPayerBalanceIsInsufficient() external {
        uint256 amount = token.balanceOf(payer) + 1;

        vm.startPrank(payer);
        token.approve(address(router), amount);
        vm.expectRevert();
        router.pay(IERC20(address(token)), recipient, amount, REFERENCE);
        vm.stopPrank();
    }

    function testPayRevertsWhenAllowanceIsInsufficient() external {
        vm.startPrank(payer);
        token.approve(address(router), 1);
        vm.expectRevert();
        router.pay(IERC20(address(token)), recipient, 2, REFERENCE);
        vm.stopPrank();
    }

    function testPayRevertsWhenAmountIsZero() external {
        vm.expectRevert(PaymentRouter.AmountMustBePositive.selector);

        vm.prank(payer);
        router.pay(IERC20(address(token)), recipient, 0, REFERENCE);
    }

    function testPayRevertsWhenRecipientIsZeroAddress() external {
        vm.expectRevert(PaymentRouter.RecipientMustNotBeZeroAddress.selector);

        vm.prank(payer);
        router.pay(IERC20(address(token)), address(0), 1, REFERENCE);
    }
}
