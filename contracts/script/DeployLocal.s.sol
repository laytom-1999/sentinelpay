// SPDX-License-Identifier: MIT
pragma solidity 0.8.28;

import {Script} from "forge-std/Script.sol";

import {MockUSDC} from "../src/MockUSDC.sol";
import {MockDAI} from "../src/MockDAI.sol";
import {PaymentRouter} from "../src/PaymentRouter.sol";

/// @notice Deploys local-only contracts and writes public addresses to deployments/local.json.
/// @dev Private keys are read from environment variables and are never written to the deployment file.
contract DeployLocal is Script {
    uint256 private constant INITIAL_TEST_BALANCE = 10_000_000_000;

    function run() external returns (MockUSDC token, MockDAI dai, PaymentRouter router) {
        uint256 deployerPrivateKey = vm.envUint("ANVIL_DEPLOYER_PRIVATE_KEY");
        address deployer = vm.addr(deployerPrivateKey);
        address payerOne = vm.envAddress("ANVIL_PAYER_ONE");
        address payerTwo = vm.envAddress("ANVIL_PAYER_TWO");

        vm.startBroadcast(deployerPrivateKey);
        token = new MockUSDC();
        dai = new MockDAI();
        router = new PaymentRouter();
        token.mint(deployer, INITIAL_TEST_BALANCE);
        dai.mint(deployer, INITIAL_TEST_BALANCE * 1e12);
        token.mint(payerOne, INITIAL_TEST_BALANCE);
        token.mint(payerTwo, INITIAL_TEST_BALANCE);
        dai.mint(payerOne, INITIAL_TEST_BALANCE * 1e12);
        dai.mint(payerTwo, INITIAL_TEST_BALANCE * 1e12);
        vm.stopBroadcast();

        string memory deployment = "local";
        string memory json = vm.serializeAddress(deployment, "mockUsdc", address(token));
        json = vm.serializeAddress(deployment, "mockDai", address(dai));
        json = vm.serializeAddress(deployment, "paymentRouter", address(router));
        json = vm.serializeAddress(deployment, "payerOne", payerOne);
        json = vm.serializeAddress(deployment, "payerTwo", payerTwo);
        vm.writeJson(json, "./deployments/local.json");
    }
}
